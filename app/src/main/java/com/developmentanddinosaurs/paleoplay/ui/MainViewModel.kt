package com.developmentanddinosaurs.paleoplay.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.developmentanddinosaurs.paleoplay.data.GameUsageEntry
import com.developmentanddinosaurs.paleoplay.data.InstalledAppInfo
import com.developmentanddinosaurs.paleoplay.data.PreferencesStore
import com.developmentanddinosaurs.paleoplay.data.UsageCollector
import com.developmentanddinosaurs.paleoplay.data.UsageExporter
import com.developmentanddinosaurs.paleoplay.worker.DailyExportWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

data class MainUiState(
    val hasUsageAccess: Boolean = false,
    val exportFolderName: String? = null,
    val autoExportEnabled: Boolean = true,
    val includeToday: Boolean = false,
    val isExporting: Boolean = false,
    val lastExportSummary: String? = null,
    val statusMessage: String? = null,
    val todayGames: List<GameUsageEntry> = emptyList(),
    val yesterdayGames: List<GameUsageEntry> = emptyList(),
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val customIncluded: Set<String> = emptySet(),
    val excluded: Set<String> = emptySet(),
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val store = PreferencesStore(application)
    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        val ctx = getApplication<Application>()
        val hasAccess = UsageCollector.hasUsageAccessPermission(ctx)
        val treeUri = store.getExportTreeUri()
        val folderName = treeUri?.let { DocumentFile.fromTreeUri(ctx, it)?.name ?: it.lastPathSegment }
        val customIncluded = store.getCustomIncludedPackages()
        val excluded = store.getExcludedPackages()

        _uiState.update {
            it.copy(
                hasUsageAccess = hasAccess,
                exportFolderName = folderName,
                autoExportEnabled = store.isAutoExportEnabled(),
                lastExportSummary = store.getLastExportSummary(),
                customIncluded = customIncluded,
                excluded = excluded,
            )
        }

        if (hasAccess) {
            refreshPreview(customIncluded, excluded)
        }
    }

    private fun refreshPreview(included: Set<String>, excluded: Set<String>) {
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val today = LocalDate.now()
            val todayExport = UsageCollector.collectForDate(
                context = ctx,
                date = today,
                includedPackages = included,
                excludedPackages = excluded,
            )
            val yesterdayExport = UsageCollector.collectForDate(
                context = ctx,
                date = today.minusDays(1),
                includedPackages = included,
                excludedPackages = excluded,
            )
            _uiState.update {
                it.copy(
                    todayGames = todayExport.games,
                    yesterdayGames = yesterdayExport.games,
                )
            }
        }
    }

    fun loadInstalledApps() {
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val apps = UsageCollector.listInstalledApps(ctx)
            _uiState.update { it.copy(installedApps = apps) }
        }
    }

    fun onFolderSelected(uri: Uri) {
        val ctx = getApplication<Application>()
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(uri, flags)
        }
        store.setExportTreeUri(uri)
        if (store.isAutoExportEnabled()) {
            DailyExportWorker.schedule(ctx)
        }
        refresh()
    }

    fun setAutoExport(enabled: Boolean) {
        val ctx = getApplication<Application>()
        store.setAutoExportEnabled(enabled)
        if (enabled && store.getExportTreeUri() != null) {
            DailyExportWorker.schedule(ctx)
        } else {
            DailyExportWorker.cancel(ctx)
        }
        _uiState.update { it.copy(autoExportEnabled = enabled) }
    }

    fun setIncludeToday(include: Boolean) {
        _uiState.update { it.copy(includeToday = include) }
    }

    fun toggleAppTracked(app: InstalledAppInfo, tracked: Boolean) {
        val included = store.getCustomIncludedPackages().toMutableSet()
        val excluded = store.getExcludedPackages().toMutableSet()

        if (app.isDetectedGame) {
            if (tracked) excluded.remove(app.packageName) else excluded.add(app.packageName)
            included.remove(app.packageName)
        } else {
            if (tracked) included.add(app.packageName) else included.remove(app.packageName)
            excluded.remove(app.packageName)
        }

        store.setCustomIncludedPackages(included)
        store.setExcludedPackages(excluded)
        _uiState.update { it.copy(customIncluded = included, excluded = excluded) }
        if (_uiState.value.hasUsageAccess) {
            refreshPreview(included, excluded)
        }
    }

    fun exportNow() {
        val ctx = getApplication<Application>()
        val treeUri = store.getExportTreeUri()
        if (treeUri == null) {
            _uiState.update { it.copy(statusMessage = "Pick an export folder first.") }
            return
        }

        _uiState.update { it.copy(isExporting = true, statusMessage = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val result = UsageExporter.exportRecentDays(
                context = ctx,
                treeUri = treeUri,
                daysBack = 7,
                includeToday = _uiState.value.includeToday,
                includedPackages = store.getCustomIncludedPackages(),
                excludedPackages = store.getExcludedPackages(),
            )
            val summary = if (result.error != null) {
                "Export failed: ${result.error}"
            } else {
                "Exported ${result.filesWritten} day(s), ${result.totalMinutes}m total (${result.exportedAtIso.take(16).replace('T', ' ')} UTC)"
            }
            store.setLastExportSummary(summary)
            _uiState.update {
                it.copy(
                    isExporting = false,
                    lastExportSummary = summary,
                    statusMessage = summary,
                )
            }
        }
    }
}
