package uk.co.developmentanddinosaurs.paleoplay.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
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
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.TimeUnit

class DailyExportWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val store = PreferencesStore(applicationContext)
        var shouldRetry = false
        val summaryParts = mutableListOf<String>()

        val museum = MuseumSync(applicationContext)
        if (museum.isConnected) {
            val result = museum.sendRecent(store, includeToday = false)
            summaryParts.add(result.message)
            shouldRetry = result.retry
        }
        val nintendo = NintendoSync(applicationContext, museum)
        if (museum.isConnected && nintendo.isConnected) {
            val result = nintendo.send()
            summaryParts.add(result.message)
            shouldRetry = shouldRetry || result.retry
        }
        val playStation = PlayStationSync(applicationContext, museum)
        if (museum.isConnected && playStation.isConnected) {
            val result = playStation.send()
            summaryParts.add(result.message)
            shouldRetry = shouldRetry || result.retry
        }
        val xbox = XboxSync(applicationContext, museum)
        if (museum.isConnected && xbox.isConnected) {
            val result = xbox.send()
            summaryParts.add(result.message)
            shouldRetry = shouldRetry || result.retry
        }

        // Last of Museum's, so that it has had time to look up any new games.
        val screenshots = MuseumScreenshots(applicationContext, museum)
        if (screenshots.isOn) {
            val result = screenshots.send(store)
            summaryParts.add(result.message)
            shouldRetry = shouldRetry || result.retry
        }

        if (store.isDriveConnected()) {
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
        store.getExportTreeUri()?.let { treeUri ->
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

        store.getScreenshotsTreeUri()?.let { shotsUri ->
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
        store.setLastBackgroundSyncSummary("Last nightly sync: $finishedAt ($details)")

        return if (shouldRetry) Result.retry() else Result.success()
    }

    companion object {
        private const val WORK_NAME = "paleoplay_daily_usage_export"
        private val DISPLAY_FORMATTER = DateTimeFormatter.ofPattern("d MMM HH:mm", Locale.getDefault())

        fun schedule(context: Context, replaceExisting: Boolean = false) {
            val now = LocalDateTime.now()
            var nextRun = now.with(LocalTime.of(1, 0))
            if (!nextRun.isAfter(now)) {
                nextRun = nextRun.plusDays(1)
            }
            val initialDelayMinutes = Duration.between(now, nextRun).toMinutes().coerceAtLeast(1)

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<DailyExportWorker>(24, TimeUnit.HOURS)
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
                            "Scheduled (~01:00 nightly)"
                        }
                    }
                    else -> null
                }
            }.getOrNull()
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}
