package com.developmentanddinosaurs.paleoplay.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.developmentanddinosaurs.paleoplay.data.PreferencesStore
import com.developmentanddinosaurs.paleoplay.data.ScreenshotSyncer
import com.developmentanddinosaurs.paleoplay.data.UsageExporter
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

        store.getExportTreeUri()?.let { treeUri ->
            val result = UsageExporter.exportRecentDays(
                context = applicationContext,
                treeUri = treeUri,
                daysBack = 7,
                includeToday = false,
                includedPackages = store.getCustomIncludedPackages(),
                excludedPackages = store.getExcludedPackages(),
            )
            if (result.error != null) {
                store.setLastExportSummary("Auto-export failed: ${result.error}")
                shouldRetry = true
            } else {
                store.setLastExportSummary(
                    "Auto-exported ${result.filesWritten} day(s), ${result.totalMinutes}m total (${result.exportedAtIso.take(16).replace('T', ' ')} UTC)"
                )
            }
        }

        store.getScreenshotsTreeUri()?.let { shotsUri ->
            val shotResult = ScreenshotSyncer.syncGameScreenshots(
                context = applicationContext,
                destTreeUri = shotsUri,
                store = store,
                daysBack = 14,
            )
            if (shotResult.error != null) {
                store.setLastScreenshotSummary("Auto-sync failed: ${shotResult.error}")
                shouldRetry = true
            } else {
                store.setLastScreenshotSummary(
                    "Auto-synced ${shotResult.copiedCount} new screenshot(s) (${shotResult.matchedTotal} matched, ${shotResult.syncedAtIso.take(16).replace('T', ' ')} UTC)"
                )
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

            val request = PeriodicWorkRequestBuilder<DailyExportWorker>(24, TimeUnit.HOURS)
                .setInitialDelay(initialDelayMinutes, TimeUnit.MINUTES)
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
