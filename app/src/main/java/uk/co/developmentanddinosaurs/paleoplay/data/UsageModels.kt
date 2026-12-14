package uk.co.developmentanddinosaurs.paleoplay.data

import kotlinx.serialization.Serializable

@Serializable
data class DailyUsageExport(
    val schemaVersion: Int = 1,
    val date: String,
    val deviceId: String = "",
    val timezone: String,
    val exportedAt: String,
    val games: List<GameUsageEntry>,
)

@Serializable
data class GameUsageEntry(
    val packageName: String,
    val appName: String,
    val minutes: Int,
    val foregroundMs: Long,
)

data class InstalledAppInfo(
    val packageName: String,
    val appName: String,
    val isDetectedGame: Boolean,
)

data class ExportResult(
    val filesWritten: Int,
    val daysWithPlaytime: Int,
    val totalMinutes: Int,
    val exportedAtIso: String,
    val error: String? = null,
)
