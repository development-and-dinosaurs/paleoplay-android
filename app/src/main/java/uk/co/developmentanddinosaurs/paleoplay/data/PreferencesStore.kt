package uk.co.developmentanddinosaurs.paleoplay.data

import android.content.Context
import android.net.Uri
import uk.co.developmentanddinosaurs.paleoplay.worker.SyncTimes
import java.time.LocalDate

class PreferencesStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isDriveConnected(): Boolean =
        prefs.getBoolean(KEY_DRIVE_CONNECTED, false)

    fun setDriveConnected(connected: Boolean) {
        prefs.edit().putBoolean(KEY_DRIVE_CONNECTED, connected).apply()
    }

    fun getExportTreeUri(): Uri? =
        prefs.getString(KEY_EXPORT_URI, null)?.let { Uri.parse(it) }

    fun setExportTreeUri(uri: Uri?) {
        prefs.edit().apply {
            if (uri == null) remove(KEY_EXPORT_URI) else putString(KEY_EXPORT_URI, uri.toString())
        }.apply()
    }

    fun getScreenshotsTreeUri(): Uri? =
        prefs.getString(KEY_SCREENSHOTS_URI, null)?.let { Uri.parse(it) }

    fun setScreenshotsTreeUri(uri: Uri?) {
        prefs.edit().apply {
            if (uri == null) remove(KEY_SCREENSHOTS_URI) else putString(KEY_SCREENSHOTS_URI, uri.toString())
        }.apply()
    }

    fun getCopiedScreenshots(): Set<String> =
        prefs.getStringSet(KEY_COPIED_SCREENSHOTS, emptySet())?.toSet() ?: emptySet()

    fun setCopiedScreenshots(names: Set<String>) {
        prefs.edit().putStringSet(KEY_COPIED_SCREENSHOTS, names.toSet()).apply()
    }

    fun getLastScreenshotSummary(): String? =
        prefs.getString(KEY_LAST_SCREENSHOT_SUMMARY, null)

    fun setLastScreenshotSummary(summary: String) {
        prefs.edit().putString(KEY_LAST_SCREENSHOT_SUMMARY, summary).apply()
    }

    fun getCustomIncludedPackages(): Set<String> =
        prefs.getStringSet(KEY_INCLUDED_PACKAGES, emptySet())?.toSet() ?: emptySet()

    fun setCustomIncludedPackages(packages: Set<String>) {
        prefs.edit().putStringSet(KEY_INCLUDED_PACKAGES, packages.toSet()).apply()
    }

    fun getExcludedPackages(): Set<String> =
        prefs.getStringSet(KEY_EXCLUDED_PACKAGES, emptySet())?.toSet() ?: emptySet()

    fun setExcludedPackages(packages: Set<String>) {
        prefs.edit().putStringSet(KEY_EXCLUDED_PACKAGES, packages.toSet()).apply()
    }

    fun isAutoExportEnabled(): Boolean =
        prefs.getBoolean(KEY_AUTO_EXPORT, true)

    fun setAutoExportEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_EXPORT, enabled).apply()
    }

    fun getLastExportSummary(): String? =
        prefs.getString(KEY_LAST_EXPORT_SUMMARY, null)

    fun setLastExportSummary(summary: String) {
        prefs.edit().putString(KEY_LAST_EXPORT_SUMMARY, summary).apply()
    }

    fun getLastBackgroundSyncSummary(): String? =
        prefs.getString(KEY_LAST_BACKGROUND_SYNC_SUMMARY, null)

    fun setLastBackgroundSyncSummary(summary: String) {
        prefs.edit().putString(KEY_LAST_BACKGROUND_SYNC_SUMMARY, summary).apply()
    }

    /** When a sync last finished without anything to try again. */
    fun getLastSyncMs(): Long = prefs.getLong(KEY_LAST_SYNC_MS, 0L)

    fun setLastSyncMs(ms: Long) {
        prefs.edit().putLong(KEY_LAST_SYNC_MS, ms).apply()
    }

    internal fun getDailySync(): SyncTimes.Daily = SyncTimes.Daily(
        date = prefs.getString(KEY_DAILY_DATE, null)?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
        tries = prefs.getInt(KEY_DAILY_TRIES, 0),
        done = prefs.getBoolean(KEY_DAILY_DONE, false),
    )

    internal fun setDailySync(daily: SyncTimes.Daily) {
        prefs.edit()
            .putString(KEY_DAILY_DATE, daily.date?.toString())
            .putInt(KEY_DAILY_TRIES, daily.tries)
            .putBoolean(KEY_DAILY_DONE, daily.done)
            .apply()
    }

    fun getScheduleVersion(): Int = prefs.getInt(KEY_SCHEDULE_VERSION, 1)

    fun setScheduleVersion(version: Int) {
        prefs.edit().putInt(KEY_SCHEDULE_VERSION, version).apply()
    }

    companion object {
        private const val KEY_LAST_SYNC_MS = "last_sync_ms"
        private const val KEY_DAILY_DATE = "daily_sync_date"
        private const val KEY_DAILY_TRIES = "daily_sync_tries"
        private const val KEY_DAILY_DONE = "daily_sync_done"
        private const val KEY_SCHEDULE_VERSION = "schedule_version"
        private const val PREFS_NAME = "paleoplay_prefs"
        private const val KEY_DRIVE_CONNECTED = "drive_connected"
        private const val KEY_EXPORT_URI = "export_tree_uri"
        private const val KEY_SCREENSHOTS_URI = "screenshots_tree_uri"
        private const val KEY_COPIED_SCREENSHOTS = "copied_screenshots"
        private const val KEY_LAST_SCREENSHOT_SUMMARY = "last_screenshot_summary"
        private const val KEY_INCLUDED_PACKAGES = "custom_included_packages"
        private const val KEY_EXCLUDED_PACKAGES = "excluded_packages"
        private const val KEY_AUTO_EXPORT = "auto_export_enabled"
        private const val KEY_LAST_EXPORT_SUMMARY = "last_export_summary"
        private const val KEY_LAST_BACKGROUND_SYNC_SUMMARY = "last_background_sync_summary"
    }
}
