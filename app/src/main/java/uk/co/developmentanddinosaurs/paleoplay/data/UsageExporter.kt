package uk.co.developmentanddinosaurs.paleoplay.data

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

object UsageExporter {
    private val json = Json {
        prettyPrint = true
        encodeDefaults = true
    }

    fun exportRecentDays(
        context: Context,
        treeUri: Uri,
        daysBack: Int = 7,
        includeToday: Boolean = false,
        includedPackages: Set<String> = emptySet(),
        excludedPackages: Set<String> = emptySet(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): ExportResult {
        val nowIso = Instant.now().toString()
        if (!UsageCollector.hasUsageAccessPermission(context)) {
            return ExportResult(0, 0, 0, nowIso, "Usage Access permission not granted")
        }

        val rootDir = DocumentFile.fromTreeUri(context, treeUri)
            ?: return ExportResult(0, 0, 0, nowIso, "Could not open export folder")
        if (!rootDir.canWrite()) {
            return ExportResult(0, 0, 0, nowIso, "Export folder is not writable")
        }

        val today = LocalDate.now(zone)
        val dates = buildList {
            for (offset in daysBack downTo 1) {
                add(today.minusDays(offset.toLong()))
            }
            if (includeToday) add(today)
        }

        var filesWritten = 0
        var daysWithPlaytime = 0
        var totalMinutes = 0

        for (date in dates) {
            val export = UsageCollector.collectForDate(
                context = context,
                date = date,
                zone = zone,
                includedPackages = includedPackages,
                excludedPackages = excludedPackages,
            )
            if (export.games.isEmpty()) continue

            daysWithPlaytime++
            totalMinutes += export.games.sumOf { it.minutes }

            val suffix = export.deviceId.takeIf { it.isNotBlank() }?.let { "-$it" }.orEmpty()
            val fileName = "usage-${export.date}$suffix.json"
            val existing = rootDir.findFile(fileName)
            val target = existing ?: rootDir.createFile("application/json", fileName)
                ?: return ExportResult(
                    filesWritten,
                    daysWithPlaytime,
                    totalMinutes,
                    nowIso,
                    "Failed to create $fileName",
                )

            val payload = json.encodeToString(export) + "\n"
            context.contentResolver.openOutputStream(target.uri, "wt")?.use { out ->
                out.write(payload.toByteArray(Charsets.UTF_8))
                out.flush()
            } ?: return ExportResult(
                filesWritten,
                daysWithPlaytime,
                totalMinutes,
                nowIso,
                "Failed to write $fileName",
            )
            filesWritten++
        }

        return ExportResult(
            filesWritten = filesWritten,
            daysWithPlaytime = daysWithPlaytime,
            totalMinutes = totalMinutes,
            exportedAtIso = nowIso,
        )
    }
}
