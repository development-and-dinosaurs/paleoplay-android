package uk.co.developmentanddinosaurs.paleoplay.worker

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import uk.co.developmentanddinosaurs.paleoplay.data.DriveAuth
import uk.co.developmentanddinosaurs.paleoplay.data.DriveAuthResult
import uk.co.developmentanddinosaurs.paleoplay.data.DriveUploader
import uk.co.developmentanddinosaurs.paleoplay.data.PreferencesStore
import uk.co.developmentanddinosaurs.paleoplay.data.ScreenshotSyncer
import uk.co.developmentanddinosaurs.paleoplay.data.UsageExporter
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.concurrent.TimeUnit

class DailyExportWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val store = PreferencesStore(applicationContext)
        var shouldRetry = false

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
                        shouldRetry = true
                    } else {
                        store.setLastExportSummary(
                            "Drive: ${usageRes.filesWritten} day(s), ${usageRes.totalMinutes}m (${usageRes.exportedAtIso.take(16).replace('T', ' ')} UTC)"
                        )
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
                            shouldRetry = true
                        } else {
                            store.setLastScreenshotSummary(
                                "Drive: ${shotRes.copiedCount} new screenshot(s) (${shotRes.matchedTotal} matched, ${shotRes.syncedAtIso.take(16).replace('T', ' ')} UTC)"
                            )
                        }
                    }
                }
                is DriveAuthResult.NeedsConsent -> {
                    store.setLastExportSummary("Google Drive needs re-authorization in app")
                }
                is DriveAuthResult.Error -> {
                    store.setLastExportSummary("Drive auth error: ${auth.message}")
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
                shouldRetry = true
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
                shouldRetry = true
            }
        }

        return if (shouldRetry) Result.retry() else Result.success()
    }

    companion object {
        private const val WORK_NAME = "paleoplay_daily_usage_export"

        fun schedule(context: Context) {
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
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request,
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
        }
    }
}
