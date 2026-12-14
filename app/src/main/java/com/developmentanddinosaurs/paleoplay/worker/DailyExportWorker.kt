package com.developmentanddinosaurs.paleoplay.worker

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.developmentanddinosaurs.paleoplay.data.PreferencesStore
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
        val treeUri = store.getExportTreeUri() ?: return Result.success()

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
            return Result.retry()
        }

        store.setLastExportSummary(
            "Auto-exported ${result.filesWritten} day(s), ${result.totalMinutes}m total (${result.exportedAtIso.take(16).replace('T', ' ')} UTC)"
        )
        return Result.success()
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
