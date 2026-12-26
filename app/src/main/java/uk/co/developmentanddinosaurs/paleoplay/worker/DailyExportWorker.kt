package uk.co.developmentanddinosaurs.paleoplay.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import uk.co.developmentanddinosaurs.paleoplay.data.DriveAuth
import uk.co.developmentanddinosaurs.paleoplay.data.DriveAuthResult
import uk.co.developmentanddinosaurs.paleoplay.data.DriveUploader
import uk.co.developmentanddinosaurs.paleoplay.data.MuseumScreenshots
import uk.co.developmentanddinosaurs.paleoplay.data.MuseumSync
import uk.co.developmentanddinosaurs.paleoplay.data.NintendoSync
import uk.co.developmentanddinosaurs.paleoplay.data.PlayStationSync
import uk.co.developmentanddinosaurs.paleoplay.data.PreferencesStore
import uk.co.developmentanddinosaurs.paleoplay.data.ScreenshotSyncer
import uk.co.developmentanddinosaurs.paleoplay.data.UsageExporter
import uk.co.developmentanddinosaurs.paleoplay.data.XboxSync
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

class DailyExportWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    // One at a time, as opening the app can start one while another is running.
    override suspend fun doWork(): Result = running.withLock { sync() }

    private suspend fun sync(): Result {
        val store = PreferencesStore(applicationContext)
        val now = LocalDateTime.now()
        val last = store.getDailySync()
        // The rest is only done once a day. Nintendo, Sony and Microsoft don't expect apps like this
        // one, so it asks them for as little as it can.
        val daily = SyncTimes.dailyDue(now, last)
        val tries = if (last.date == now.toLocalDate()) last.tries + 1 else 1
        // Noted before it starts, so that it counts even if Android stops it part way through.
        if (daily) store.setDailySync(SyncTimes.Daily(now.toLocalDate(), tries, done = false))
        var shouldRetry = false
        val summaryParts = mutableListOf<String>()

        val museum = MuseumSync(applicationContext)
        if (museum.isConnected) {
            val result = museum.sendRecent(store, includeToday = true)
            summaryParts.add(result.message)
            shouldRetry = result.retry
        }
        val nintendo = NintendoSync(applicationContext, museum)
        if (daily && museum.isConnected && nintendo.isConnected) {
            val result = nintendo.send()
            summaryParts.add(result.message)
            shouldRetry = shouldRetry || result.retry
        }
        val playStation = PlayStationSync(applicationContext, museum)
        if (daily && museum.isConnected && playStation.isConnected) {
            val result = playStation.send()
            summaryParts.add(result.message)
            shouldRetry = shouldRetry || result.retry
        }
        val xbox = XboxSync(applicationContext, museum)
        if (daily && museum.isConnected && xbox.isConnected) {
            val result = xbox.send()
            summaryParts.add(result.message)
            shouldRetry = shouldRetry || result.retry
        }

        // Last of Museum's, so that it has had time to look up any new games.
        val screenshots = MuseumScreenshots(applicationContext, museum)
        if (screenshots.isOn) {
            val result = screenshots.send(store, onlyIfChanged = true)
            summaryParts.add(result.message)
            shouldRetry = shouldRetry || result.retry
        }

        if (daily && store.isDriveConnected()) {
            when (val auth = DriveAuth.authorize(applicationContext)) {
                is DriveAuthResult.Authorized -> {
                    val usageRes = DriveUploader.uploadRecentUsage(
                        context = applicationContext,
                        accessToken = auth.accessToken,
                        daysBack = 7,
                        includeToday = false,
                        includedPackages = store.getCustomIncludedPackages(),
                        excludedPackages = store.getExcludedPackages(),
                    )
                    if (usageRes.error != null) {
                        store.setLastExportSummary("Drive usage sync failed: ${usageRes.error}")
                        summaryParts.add("usage error")
                        shouldRetry = true
                    } else {
                        store.setLastExportSummary(
                            "Drive: ${usageRes.filesWritten} day(s), ${usageRes.totalMinutes}m (${usageRes.exportedAtIso.take(16).replace('T', ' ')} UTC)"
                        )
                        summaryParts.add("${usageRes.filesWritten} day(s), ${usageRes.totalMinutes}m")
                    }

                    if (ScreenshotSyncer.hasMediaPermission(applicationContext)) {
                        val shotRes = DriveUploader.uploadRecentScreenshots(
                            context = applicationContext,
                            accessToken = auth.accessToken,
                            store = store,
                            daysBack = 14,
                        )
                        if (shotRes.error != null) {
                            store.setLastScreenshotSummary("Drive screenshot sync failed: ${shotRes.error}")
                            summaryParts.add("screenshots error")
                            shouldRetry = true
                        } else {
                            store.setLastScreenshotSummary(
                                "Drive: ${shotRes.copiedCount} new screenshot(s) (${shotRes.matchedTotal} matched, ${shotRes.syncedAtIso.take(16).replace('T', ' ')} UTC)"
                            )
                            summaryParts.add("${shotRes.copiedCount} new screenshot(s)")
                        }
                    } else {
                        store.setLastScreenshotSummary("Screenshot sync skipped: Photos permission not granted")
                        summaryParts.add("screenshots skipped (no Photos permission)")
                    }
                }
                is DriveAuthResult.NeedsConsent -> {
                    store.setLastExportSummary("Google Drive needs re-authorization in app")
                    summaryParts.add("Drive needs re-auth")
                }
                is DriveAuthResult.Error -> {
                    store.setLastExportSummary("Drive auth error: ${auth.message}")
                    summaryParts.add("Drive auth error")
                    shouldRetry = true
                }
            }
        }

        // Also support optional local folder exports if configured.
        store.getExportTreeUri()?.takeIf { daily }?.let { treeUri ->
            val result = UsageExporter.exportRecentDays(
                context = applicationContext,
                treeUri = treeUri,
                daysBack = 7,
                includeToday = false,
                includedPackages = store.getCustomIncludedPackages(),
                excludedPackages = store.getExcludedPackages(),
            )
            if (result.error != null && !store.isDriveConnected()) {
                store.setLastExportSummary("Local export failed: ${result.error}")
                summaryParts.add("local usage error")
                shouldRetry = true
            } else if (!store.isDriveConnected()) {
                summaryParts.add("${result.filesWritten} local day(s)")
            }
        }

        store.getScreenshotsTreeUri()?.takeIf { daily }?.let { shotsUri ->
            val shotResult = ScreenshotSyncer.syncGameScreenshots(
                context = applicationContext,
                destTreeUri = shotsUri,
                store = store,
                daysBack = 14,
            )
            if (shotResult.error != null && !store.isDriveConnected()) {
                store.setLastScreenshotSummary("Local screenshot sync failed: ${shotResult.error}")
                summaryParts.add("local screenshots error")
                shouldRetry = true
            } else if (!store.isDriveConnected()) {
                summaryParts.add("${shotResult.copiedCount} local screenshot(s)")
            }
        }

        val finishedAt = LocalDateTime.now().format(DISPLAY_FORMATTER)
        val details = if (summaryParts.isEmpty()) "nothing configured" else summaryParts.joinToString(" · ")
        store.setLastBackgroundSyncSummary("Last sync: $finishedAt ($details)")
        if (!shouldRetry) {
            store.setLastSyncMs(System.currentTimeMillis())
            if (daily) store.setDailySync(SyncTimes.Daily(now.toLocalDate(), tries, done = true))
        }

        // A retry can wait for hours, which would stop opening the app from starting another. The
        // regular sync is never far off anyway.
        return if (shouldRetry && CATCH_UP_NAME !in tags) Result.retry() else Result.success()
    }

    companion object {
        private const val WORK_NAME = "paleoplay_daily_usage_export"
        private const val CATCH_UP_NAME = "paleoplay_catch_up"
        private const val SCHEDULE_VERSION = 2 // raise this when the schedule below changes
        private val running = Mutex()

        /** Whether there's anywhere to send anything. */
        private fun hasTarget(context: Context, store: PreferencesStore): Boolean =
            MuseumSync(context).isConnected || store.isDriveConnected() ||
                store.getExportTreeUri() != null || store.getScreenshotsTreeUri() != null

        /** Makes sure syncs are scheduled, and moves devices that had an older schedule onto this one. */
        fun ensureScheduled(context: Context) {
            val store = PreferencesStore(context)
            if (!store.isAutoExportEnabled() || !hasTarget(context, store)) return
            val outdated = store.getScheduleVersion() != SCHEDULE_VERSION
            schedule(context, replaceExisting = outdated)
            if (outdated) store.setScheduleVersion(SCHEDULE_VERSION)
        }

        /** Syncs now if it hasn't for a while, for when the app is opened. */
        fun catchUp(context: Context) {
            val store = PreferencesStore(context)
            if (!store.isAutoExportEnabled() || !hasTarget(context, store)) return
            if (!SyncTimes.shouldCatchUp(System.currentTimeMillis(), store.getLastSyncMs())) return
            val request = OneTimeWorkRequestBuilder<DailyExportWorker>()
                .addTag(CATCH_UP_NAME)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(CATCH_UP_NAME, ExistingWorkPolicy.KEEP, request)
        }

        private val DISPLAY_FORMATTER = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.getDefault())

        fun schedule(context: Context, replaceExisting: Boolean = false) {
            val initialDelayMinutes = SyncTimes.untilNext(LocalDateTime.now()).toMinutes().coerceAtLeast(1)

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<DailyExportWorker>(SyncTimes.EVERY_HOURS, TimeUnit.HOURS)
                .setInitialDelay(initialDelayMinutes, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES)
                .build()

            val policy = if (replaceExisting) {
                ExistingPeriodicWorkPolicy.UPDATE
            } else {
                ExistingPeriodicWorkPolicy.KEEP
            }

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                policy,
                request,
            )
        }

        fun getScheduleStatus(context: Context): String? {
            return runCatching {
                val info = WorkManager.getInstance(context)
                    .getWorkInfosForUniqueWork(WORK_NAME)
                    .get()
                    .firstOrNull() ?: return null
                when (info.state) {
                    WorkInfo.State.RUNNING -> "Syncing in background now…"
                    WorkInfo.State.ENQUEUED -> {
                        val nextMs = info.nextScheduleTimeMillis
                        if (nextMs > 0L && nextMs < Long.MAX_VALUE) {
                            val formatted = Instant.ofEpochMilli(nextMs)
                                .atZone(ZoneId.systemDefault())
                                .toLocalDateTime()
                                .format(DISPLAY_FORMATTER)
                            "Scheduled · next run around $formatted"
                        } else {
                            "Scheduled every few hours"
                        }
                    }
                    else -> null
                }
            }.getOrNull()
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).run {
                cancelUniqueWork(WORK_NAME)
                cancelUniqueWork(CATCH_UP_NAME)
            }
        }
    }
}
