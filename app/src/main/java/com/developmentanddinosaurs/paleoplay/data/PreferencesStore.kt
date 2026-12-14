package com.developmentanddinosaurs.paleoplay.data

import android.content.Context
import android.net.Uri

class PreferencesStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun getExportTreeUri(): Uri? =
        prefs.getString(KEY_EXPORT_URI, null)?.let { Uri.parse(it) }

    fun setExportTreeUri(uri: Uri?) {
        prefs.edit().apply {
            if (uri == null) remove(KEY_EXPORT_URI) else putString(KEY_EXPORT_URI, uri.toString())
        }.apply()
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

    companion object {
        private const val PREFS_NAME = "paleoplay_prefs"
        private const val KEY_EXPORT_URI = "export_tree_uri"
        private const val KEY_INCLUDED_PACKAGES = "custom_included_packages"
        private const val KEY_EXCLUDED_PACKAGES = "excluded_packages"
        private const val KEY_AUTO_EXPORT = "auto_export_enabled"
        private const val KEY_LAST_EXPORT_SUMMARY = "last_export_summary"
    }
}
