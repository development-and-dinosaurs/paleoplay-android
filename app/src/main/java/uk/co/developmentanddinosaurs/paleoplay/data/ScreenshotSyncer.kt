package uk.co.developmentanddinosaurs.paleoplay.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import java.time.Instant
import java.time.temporal.ChronoUnit

data class ScreenshotCandidate(
    val mediaUri: Uri,
    val displayName: String,
    val mimeType: String,
    val matchedPackage: String,
    val dateAddedSec: Long,
)

data class ScreenshotSyncResult(
    val copiedCount: Int,
    val skippedAlreadyCopied: Int,
    val matchedTotal: Int,
    val syncedAtIso: String,
    val error: String? = null,
)

object ScreenshotSyncer {
    private val TIMESTAMP_PREFIX = Regex("""^Screenshot_\d{8}[_-]\d{6}[_-](.+)\.[^.]+$""", RegexOption.IGNORE_CASE)

    fun requiredPermission(): String =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_IMAGES
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }

    fun hasMediaPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, requiredPermission()) == PackageManager.PERMISSION_GRANTED

    /**
     * Pure filename matcher: returns the matching tracked package name if the
     * screenshot filename belongs to one of [trackedApps], or null otherwise.
     * Matches dotted or underscored package prefixes first, then normalized app
     * display names (for OEMs like Samsung that append the app title).
     */
    internal fun matchTrackedPackage(
        displayName: String,
        trackedApps: List<InstalledAppInfo>,
    ): String? {
        val match = TIMESTAMP_PREFIX.matchEntire(displayName) ?: return null
        val suffix = match.groupValues[1]
        val suffixLower = suffix.lowercase()

        // Sort longest package name first so e.g. com.foo.bar.pro matches before com.foo.bar.
        val byPkgLen = trackedApps.sortedByDescending { it.packageName.length }
        for (app in byPkgLen) {
            val dotted = app.packageName.lowercase()
            val underscored = dotted.replace('.', '_')
            if (matchesPrefixBoundary(suffixLower, dotted) || matchesPrefixBoundary(suffixLower, underscored)) {
                return app.packageName
            }
        }

        // Fallback: OEMs that write the app label (e.g. Screenshot_20261213_214500_Balatro.jpg).
        val normSuffix = normalizeLabel(suffix)
        if (normSuffix.isNotEmpty()) {
            for (app in trackedApps.sortedByDescending { it.appName.length }) {
                val normApp = normalizeLabel(app.appName)
                if (normApp.length >= 3 && normSuffix == normApp) {
                    return app.packageName
                }
            }
        }
        return null
    }

    private fun matchesPrefixBoundary(value: String, prefix: String): Boolean {
        if (!value.startsWith(prefix)) return false
        if (value.length == prefix.length) return true
        val next = value[prefix.length]
        return next == '_' || next == '-' || next == '.' || next == ' '
    }

    private fun normalizeLabel(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9]+"), "")

    fun findRecentGameScreenshots(
        context: Context,
        trackedApps: List<InstalledAppInfo>,
        daysBack: Int = 14,
    ): List<ScreenshotCandidate> {
        if (!hasMediaPermission(context) || trackedApps.isEmpty()) return emptyList()

        val cutoffSec = Instant.now().minus(daysBack.toLong(), ChronoUnit.DAYS).epochSecond
        val projection = buildList {
            add(MediaStore.Images.Media._ID)
            add(MediaStore.Images.Media.DISPLAY_NAME)
            add(MediaStore.Images.Media.MIME_TYPE)
            add(MediaStore.Images.Media.DATE_ADDED)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.Images.Media.RELATIVE_PATH)
            } else {
                @Suppress("DEPRECATION")
                add(MediaStore.Images.Media.DATA)
            }
        }.toTypedArray()

        val selection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            "${MediaStore.Images.Media.DATE_ADDED} >= ? AND ${MediaStore.Images.Media.RELATIVE_PATH} LIKE ?"
        } else {
            @Suppress("DEPRECATION")
            "${MediaStore.Images.Media.DATE_ADDED} >= ? AND ${MediaStore.Images.Media.DATA} LIKE ?"
        }
        val selectionArgs = arrayOf(cutoffSec.toString(), "%Screenshots%")
        val sortOrder = "${MediaStore.Images.Media.DATE_ADDED} DESC"

        val results = mutableListOf<ScreenshotCandidate>()
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            sortOrder,
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val mimeIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
            val dateIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)

            while (cursor.moveToNext()) {
                val displayName = cursor.getString(nameIdx) ?: continue
                val matchedPkg = matchTrackedPackage(displayName, trackedApps) ?: continue
                val id = cursor.getLong(idIdx)
                val mime = cursor.getString(mimeIdx) ?: "image/png"
                val dateAdded = cursor.getLong(dateIdx)
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                results.add(
                    ScreenshotCandidate(
                        mediaUri = uri,
                        displayName = displayName,
                        mimeType = mime,
                        matchedPackage = matchedPkg,
                        dateAddedSec = dateAdded,
                    )
                )
            }
        }
        return results
    }

    fun syncGameScreenshots(
        context: Context,
        destTreeUri: Uri,
        store: PreferencesStore,
        daysBack: Int = 14,
    ): ScreenshotSyncResult {
        val nowIso = Instant.now().toString()
        if (!hasMediaPermission(context)) {
            return ScreenshotSyncResult(0, 0, 0, nowIso, "Photos permission not granted")
        }

        val destDir = DocumentFile.fromTreeUri(context, destTreeUri)
            ?: return ScreenshotSyncResult(0, 0, 0, nowIso, "Could not open screenshots folder")
        if (!destDir.canWrite()) {
            return ScreenshotSyncResult(0, 0, 0, nowIso, "Screenshots folder is not writable")
        }

        val included = store.getCustomIncludedPackages()
        val excluded = store.getExcludedPackages()
        val trackedApps = UsageCollector.listInstalledApps(context).filter { app ->
            if (app.isDetectedGame) app.packageName !in excluded else app.packageName in included
        }

        val candidates = findRecentGameScreenshots(context, trackedApps, daysBack)
        val alreadyCopied = store.getCopiedScreenshots().toMutableSet()

        var copied = 0
        var skipped = 0

        for (item in candidates) {
            if (item.displayName in alreadyCopied) {
                skipped++
                continue
            }
            if (destDir.findFile(item.displayName) != null) {
                alreadyCopied.add(item.displayName)
                skipped++
                continue
            }

            val target = destDir.createFile(item.mimeType, item.displayName)
                ?: return ScreenshotSyncResult(
                    copied,
                    skipped,
                    candidates.size,
                    nowIso,
                    "Failed to create ${item.displayName}",
                )

            val ok = try {
                context.contentResolver.openInputStream(item.mediaUri)?.use { input ->
                    context.contentResolver.openOutputStream(target.uri)?.use { output ->
                        input.copyTo(output)
                        output.flush()
                        true
                    }
                } ?: false
            } catch (_: Exception) {
                false
            }

            if (!ok) {
                target.delete()
                return ScreenshotSyncResult(
                    copied,
                    skipped,
                    candidates.size,
                    nowIso,
                    "Failed to copy ${item.displayName}",
                )
            }

            alreadyCopied.add(item.displayName)
            copied++
        }

        // Keep the copied set bounded to the most recent 500 filenames.
        val trimmed = if (alreadyCopied.size > 500) {
            alreadyCopied.sortedDescending().take(500).toSet()
        } else {
            alreadyCopied
        }
        store.setCopiedScreenshots(trimmed)

        return ScreenshotSyncResult(
            copiedCount = copied,
            skippedAlreadyCopied = skipped,
            matchedTotal = candidates.size,
            syncedAtIso = nowIso,
        )
    }
}
