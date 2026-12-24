package uk.co.developmentanddinosaurs.paleoplay.data

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

enum class ForegroundEventType {
    RESUMED,
    PAUSED,
}

data class UsageEventSample(
    val packageName: String,
    val timestampMs: Long,
    val type: ForegroundEventType,
    val className: String = "",
)

object UsageCollector {
    private const val MIN_FOREGROUND_MS = 30_000L

    fun deviceSlug(): String {
        val raw = Build.MODEL.orEmpty().lowercase()
        val slug = raw.replace(Regex("[^a-z0-9]+"), "-").trim('-')
        return slug.ifEmpty { "android" }
    }

    fun hasUsageAccessPermission(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun isDetectedGame(appInfo: ApplicationInfo): Boolean {
        if (appInfo.category == ApplicationInfo.CATEGORY_GAME) return true
        @Suppress("DEPRECATION")
        return (appInfo.flags and ApplicationInfo.FLAG_IS_GAME) != 0
    }

    fun listInstalledApps(context: Context): List<InstalledAppInfo> {
        val pm = context.packageManager
        val apps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getInstalledApplications(PackageManager.ApplicationInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getInstalledApplications(0)
        }
        return apps
            .filter { it.packageName != context.packageName }
            .filter { pm.getLaunchIntentForPackage(it.packageName) != null || isDetectedGame(it) }
            .map { info ->
                InstalledAppInfo(
                    packageName = info.packageName,
                    appName = pm.getApplicationLabel(info)?.toString()?.trim().orEmpty()
                        .ifEmpty { info.packageName },
                    isDetectedGame = isDetectedGame(info),
                )
            }
            .sortedWith(compareByDescending<InstalledAppInfo> { it.isDetectedGame }.thenBy { it.appName.lowercase() })
    }

    /**
     * Raw foreground (resumed/paused) events between [startMs] and [endMs].
     * Android keeps these for roughly 7-10 days.
     */
    fun loadForegroundEvents(context: Context, startMs: Long, endMs: Long): List<UsageEventSample> {
        if (endMs <= startMs || !hasUsageAccessPermission(context)) return emptyList()
        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        return loadForegroundEvents(usm, startMs, endMs)
    }

    private fun loadForegroundEvents(usm: UsageStatsManager, startMs: Long, endMs: Long): List<UsageEventSample> {
        val samples = mutableListOf<UsageEventSample>()
        val usageEvents = usm.queryEvents(startMs, endMs)
        val event = UsageEvents.Event()
        while (usageEvents.hasNextEvent()) {
            usageEvents.getNextEvent(event)
            val pkg = event.packageName ?: continue
            val mappedType = when (event.eventType) {
                UsageEvents.Event.ACTIVITY_RESUMED -> ForegroundEventType.RESUMED
                UsageEvents.Event.ACTIVITY_PAUSED,
                UsageEvents.Event.ACTIVITY_STOPPED,
                -> ForegroundEventType.PAUSED
                else -> null
            } ?: continue
            samples.add(
                UsageEventSample(
                    packageName = pkg,
                    timestampMs = event.timeStamp,
                    type = mappedType,
                    className = event.className.orEmpty(),
                ),
            )
        }
        return samples
    }

    fun collectForDate(
        context: Context,
        date: LocalDate,
        zone: ZoneId = ZoneId.systemDefault(),
        includedPackages: Set<String> = emptySet(),
        excludedPackages: Set<String> = emptySet(),
        nowMs: Long = System.currentTimeMillis(),
    ): DailyUsageExport {
        val windowStartMs = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val windowEndMs = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val effectiveEndMs = minOf(windowEndMs, nowMs)

        val usm = context.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val samples = if (effectiveEndMs > windowStartMs) {
            loadForegroundEvents(usm, windowStartMs, effectiveEndMs)
        } else {
            emptyList()
        }

        var durationsByPkg = computeForegroundDurations(samples, windowStartMs, effectiveEndMs)
        // Android purges raw UsageEvents after ~7-10 days. When no raw events
        // exist for an older date, fall back to INTERVAL_DAILY aggregate buckets
        // (typically retained for ~30 days).
        if (samples.isEmpty() && effectiveEndMs > windowStartMs) {
            val dailyStats = usm.queryUsageStats(
                UsageStatsManager.INTERVAL_DAILY,
                windowStartMs,
                effectiveEndMs,
            ).orEmpty()
            val fallback = mutableMapOf<String, Long>()
            for (stat in dailyStats) {
                val pkg = stat.packageName ?: continue
                val fgMs = stat.totalTimeInForeground
                if (fgMs <= 0L) continue
                val bucketMid = (stat.firstTimeStamp + stat.lastTimeStamp) / 2L
                if (bucketMid in windowStartMs until windowEndMs) {
                    fallback[pkg] = (fallback[pkg] ?: 0L) + fgMs
                }
            }
            durationsByPkg = fallback
        }
        val pm = context.packageManager

        val games = durationsByPkg.entries
            .filter { (pkg, ms) ->
                ms >= MIN_FOREGROUND_MS &&
                    pkg != context.packageName &&
                    pkg !in excludedPackages &&
                    isTrackedPackage(pm, pkg, includedPackages)
            }
            .map { (pkg, ms) ->
                val minutes = (ms / 60_000.0).roundToInt().coerceAtLeast(1)
                GameUsageEntry(
                    packageName = pkg,
                    appName = resolveAppName(pm, pkg),
                    minutes = minutes,
                    foregroundMs = ms,
                )
            }
            .sortedWith(compareByDescending<GameUsageEntry> { it.foregroundMs }.thenBy { it.packageName })

        return DailyUsageExport(
            schemaVersion = 1,
            date = date.toString(),
            deviceId = deviceSlug(),
            timezone = zone.id,
            exportedAt = Instant.ofEpochMilli(nowMs).toString(),
            games = games,
        )
    }

    private fun isTrackedPackage(
        pm: PackageManager,
        packageName: String,
        includedPackages: Set<String>,
    ): Boolean {
        if (packageName in includedPackages) return true
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            isDetectedGame(info)
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    private fun resolveAppName(pm: PackageManager, packageName: String): String {
        return try {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(info)?.toString()?.trim().orEmpty().ifEmpty { packageName }
        } catch (_: PackageManager.NameNotFoundException) {
            packageName
        }
    }

    /**
     * Pure aggregation of foreground durations within [windowStartMs, windowEndMs].
     */
    internal fun computeForegroundDurations(
        events: List<UsageEventSample>,
        windowStartMs: Long,
        windowEndMs: Long,
    ): Map<String, Long> {
        if (windowEndMs <= windowStartMs) return emptyMap()
        val totals = mutableMapOf<String, Long>()
        val activeStart = mutableMapOf<String, Long>()
        val activeActivities = mutableMapOf<String, MutableSet<String>>()
        val seenEvent = mutableSetOf<String>()

        val sortedEvents = events.sortedWith(
            compareBy<UsageEventSample> { it.timestampMs }
                .thenBy { if (it.type == ForegroundEventType.PAUSED) 0 else 1 },
        )

        for (ev in sortedEvents) {
            val ts = ev.timestampMs.coerceIn(windowStartMs, windowEndMs)
            when (ev.type) {
                ForegroundEventType.RESUMED -> {
                    seenEvent.add(ev.packageName)
                    activeActivities.getOrPut(ev.packageName) { mutableSetOf() }.add(ev.className)
                    if (ev.packageName !in activeStart) {
                        activeStart[ev.packageName] = ts
                    }
                }
                ForegroundEventType.PAUSED -> {
                    val activeSet = activeActivities[ev.packageName]
                    if (activeSet != null) {
                        // Ignore pause/stop from a previous activity while another activity
                        // of the same package (e.g. GameActivity) is still resumed.
                        if (ev.className in activeSet) {
                            activeSet.remove(ev.className)
                        } else if (activeSet.isNotEmpty()) {
                            seenEvent.add(ev.packageName)
                            continue
                        }
                        if (activeSet.isNotEmpty()) {
                            seenEvent.add(ev.packageName)
                            continue
                        }
                        activeActivities.remove(ev.packageName)
                    }
                    val start = activeStart.remove(ev.packageName)
                    if (start != null) {
                        totals[ev.packageName] = (totals[ev.packageName] ?: 0L) + (ts - start)
                    } else if (ev.packageName !in seenEvent) {
                        // App was already in foreground across windowStartMs.
                        totals[ev.packageName] = (totals[ev.packageName] ?: 0L) + (ts - windowStartMs)
                    }
                    seenEvent.add(ev.packageName)
                }
            }
        }

        // Close any apps still in foreground at windowEndMs.
        for ((pkg, start) in activeStart) {
            totals[pkg] = (totals[pkg] ?: 0L) + (windowEndMs - start)
        }

        return totals.filterValues { it > 0L }
    }
}
