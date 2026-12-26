package uk.co.developmentanddinosaurs.paleoplay.data

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

data class ScreenshotCandidate(
    val mediaUri: Uri,
    val displayName: String,
    /** Name to write in the destination; adds the package when the original name has none. */
    val uploadName: String,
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

    // Stock Android / Pixel names screenshots without the app, e.g.
    // Screenshot_20261213-103751.png (or ~2 for duplicates).
    private val BARE_TIMESTAMP = Regex("""^Screenshot_(\d{8})[_-](\d{6})(?:~\d+)?\.([A-Za-z0-9]+)$""", RegexOption.IGNORE_CASE)

    private val NAME_DATE = Regex("""^Screenshot_(\d{8})[_-]""", RegexOption.IGNORE_CASE)

    // DATE_TAKEN is stamped when the file is saved, slightly after capture.
    private const val SAVE_LAG_MS = 2_000L

    // Look this far before the oldest screenshot so an app already open at
    // capture time still has its resume event in the window.
    private const val EVENT_LOOKBACK_MS = 6 * 60 * 60 * 1000L

    // A game paused this recently still counts as on screen.
    private const val FOREGROUND_GRACE_MS = 30_000L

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

    /**
     * For a screenshot named without an app (Pixel style), returns the name to
     * upload with [packageName] appended in the underscored form Paleoplay
     * already parses, e.g. Screenshot_20261213_103751_com_nianticlabs_pokemongo.png.
     * Returns null if [displayName] is not a bare timestamp name.
     */
    internal fun attributedName(displayName: String, packageName: String): String? {
        val m = BARE_TIMESTAMP.matchEntire(displayName) ?: return null
        val (date, time, ext) = m.destructured
        return "Screenshot_${date}_${time}_${packageName.replace('.', '_')}.$ext"
    }

    internal fun isBareTimestampName(displayName: String): Boolean =
        BARE_TIMESTAMP.matchEntire(displayName) != null

    /**
     * Pure lookup of the app on screen at [atMs], ignoring [ignoredPackages]
     * (launchers and System UI, which take the foreground when a screenshot is
     * taken from Recents). Returns the most recently resumed app still open;
     * failing that, the app that paused most recently if it paused within
     * [graceMs] of [atMs]. Null if neither applies.
     */
    internal fun foregroundPackageAt(
        events: List<UsageEventSample>,
        atMs: Long,
        ignoredPackages: Set<String> = emptySet(),
        graceMs: Long = FOREGROUND_GRACE_MS,
    ): String? {
        val active = mutableMapOf<String, Long>()
        var lastPaused: Pair<String, Long>? = null
        for (ev in events.sortedBy { it.timestampMs }) {
            if (ev.timestampMs > atMs) break
            if (ev.packageName in ignoredPackages) continue
            when (ev.type) {
                ForegroundEventType.RESUMED -> active[ev.packageName] = ev.timestampMs
                ForegroundEventType.PAUSED -> {
                    if (active.remove(ev.packageName) != null) {
                        lastPaused = ev.packageName to ev.timestampMs
                    }
                }
            }
        }
        active.maxByOrNull { it.value }?.let { return it.key }
        return lastPaused?.takeIf { atMs - it.second <= graceMs }?.first
    }

    private fun launcherAndSystemPackages(context: Context): Set<String> {
        val pm = context.packageManager
        val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val launchers = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.queryIntentActivities(home, PackageManager.ResolveInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.queryIntentActivities(home, 0)
        }.map { it.activityInfo.packageName }
        return (launchers + "com.android.systemui").toSet()
    }

    private fun matchesPrefixBoundary(value: String, prefix: String): Boolean {
        if (!value.startsWith(prefix)) return false
        if (value.length == prefix.length) return true
        val next = value[prefix.length]
        return next == '_' || next == '-' || next == '.' || next == ' '
    }

    private fun normalizeLabel(raw: String): String =
        raw.lowercase().replace(Regex("[^a-z0-9]+"), "")

    /** The games whose playtime and screenshots are sent. */
    fun trackedApps(context: Context, store: PreferencesStore): List<InstalledAppInfo> {
        val included = store.getCustomIncludedPackages()
        val excluded = store.getExcludedPackages()
        return UsageCollector.listInstalledApps(context).filter { app ->
            if (app.isDetectedGame) app.packageName !in excluded else app.packageName in included
        }
    }

    /** The day a screenshot was taken, from its name, which uses the device's own time. */
    internal fun captureDate(displayName: String): LocalDate? {
        val digits = NAME_DATE.find(displayName)?.groupValues?.get(1) ?: return null
        return runCatching { LocalDate.parse(digits, DateTimeFormatter.BASIC_ISO_DATE) }.getOrNull()
    }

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
            add(MediaStore.Images.Media.DATE_TAKEN)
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

        data class Unattributed(val uri: Uri, val displayName: String, val mime: String, val dateAdded: Long, val takenMs: Long)

        val results = mutableListOf<ScreenshotCandidate>()
        val unattributed = mutableListOf<Unattributed>()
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
            val takenIdx = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_TAKEN)

            while (cursor.moveToNext()) {
                val displayName = cursor.getString(nameIdx) ?: continue
                val id = cursor.getLong(idIdx)
                val mime = cursor.getString(mimeIdx) ?: "image/png"
                val dateAdded = cursor.getLong(dateIdx)
                val uri = ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id)
                val matchedPkg = matchTrackedPackage(displayName, trackedApps)
                if (matchedPkg == null) {
                    if (isBareTimestampName(displayName)) {
                        val taken = if (cursor.isNull(takenIdx)) 0L else cursor.getLong(takenIdx)
                        val takenMs = if (taken > 0L) taken else dateAdded * 1000L
                        unattributed.add(Unattributed(uri, displayName, mime, dateAdded, takenMs))
                    }
                    continue
                }
                results.add(
                    ScreenshotCandidate(
                        mediaUri = uri,
                        displayName = displayName,
                        uploadName = displayName,
                        mimeType = mime,
                        matchedPackage = matchedPkg,
                        dateAddedSec = dateAdded,
                    )
                )
            }
        }

        // Names without an app: attribute to whatever was in the foreground
        // when the screenshot was taken, if that app is a tracked game.
        if (unattributed.isNotEmpty()) {
            val trackedPkgs = trackedApps.map { it.packageName }.toSet()
            val startMs = unattributed.minOf { it.takenMs } - EVENT_LOOKBACK_MS
            val events = UsageCollector.loadForegroundEvents(context, startMs, System.currentTimeMillis())
            val ignored = launcherAndSystemPackages(context)
            for (item in unattributed) {
                val pkg = foregroundPackageAt(events, item.takenMs - SAVE_LAG_MS, ignored) ?: continue
                if (pkg !in trackedPkgs) continue
                val uploadName = attributedName(item.displayName, pkg) ?: continue
                results.add(
                    ScreenshotCandidate(
                        mediaUri = item.uri,
                        displayName = item.displayName,
                        uploadName = uploadName,
                        mimeType = item.mime,
                        matchedPackage = pkg,
                        dateAddedSec = item.dateAdded,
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

        val candidates = findRecentGameScreenshots(context, trackedApps(context, store), daysBack)
        val alreadyCopied = store.getCopiedScreenshots().toMutableSet()

        var copied = 0
        var skipped = 0

        for (item in candidates) {
            if (item.displayName in alreadyCopied) {
                skipped++
                continue
            }
            if (destDir.findFile(item.uploadName) != null) {
                alreadyCopied.add(item.displayName)
                skipped++
                continue
            }

            val target = destDir.createFile(item.mimeType, item.uploadName)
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
