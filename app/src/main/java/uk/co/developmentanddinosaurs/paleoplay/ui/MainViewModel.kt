package uk.co.developmentanddinosaurs.paleoplay.ui

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.IntentSender
import android.net.Uri
import android.os.PowerManager
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import uk.co.developmentanddinosaurs.paleoplay.data.DriveAuth
import uk.co.developmentanddinosaurs.paleoplay.data.DriveAuthResult
import uk.co.developmentanddinosaurs.paleoplay.data.DriveUploader
import uk.co.developmentanddinosaurs.paleoplay.data.GameUsageEntry
import uk.co.developmentanddinosaurs.paleoplay.data.InstalledAppInfo
import uk.co.developmentanddinosaurs.paleoplay.data.MuseumScreenshots
import uk.co.developmentanddinosaurs.paleoplay.data.MuseumSync
import uk.co.developmentanddinosaurs.paleoplay.data.NintendoSignedOutException
import uk.co.developmentanddinosaurs.paleoplay.data.NintendoSync
import uk.co.developmentanddinosaurs.paleoplay.data.PlayStationSignedOutException
import uk.co.developmentanddinosaurs.paleoplay.data.PlayStationSync
import uk.co.developmentanddinosaurs.paleoplay.data.PreferencesStore
import uk.co.developmentanddinosaurs.paleoplay.data.ScreenshotSyncer
import uk.co.developmentanddinosaurs.paleoplay.data.UsageCollector
import uk.co.developmentanddinosaurs.paleoplay.data.UsageExporter
import uk.co.developmentanddinosaurs.paleoplay.data.XboxApi
import uk.co.developmentanddinosaurs.paleoplay.data.XboxSignedOutException
import uk.co.developmentanddinosaurs.paleoplay.data.XboxSync
import uk.co.developmentanddinosaurs.paleoplay.worker.DailyExportWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate

data class MainUiState(
    val hasUsageAccess: Boolean = false,
    val hasMediaAccess: Boolean = false,
    val isIgnoringBatteryOptimizations: Boolean = true,
    val museumConnected: Boolean = false,
    val museumUsername: String? = null,
    val museumScreenshots: Boolean = false,
    val museumScreenshotsBusy: Boolean = false,
    val museumScreenshotsMessage: String? = null,
    val museumBusy: Boolean = false,
    val museumMessage: String? = null,
    val nintendoConnected: Boolean = false,
    val nintendoBusy: Boolean = false,
    val nintendoMessage: String? = null,
    val playStationConnected: Boolean = false,
    val playStationBusy: Boolean = false,
    val playStationMessage: String? = null,
    val xboxConnected: Boolean = false,
    val xboxBusy: Boolean = false,
    val xboxMessage: String? = null,
    val driveConnected: Boolean = false,
    val driveStatusMessage: String? = null,
    val exportFolderName: String? = null,
    val screenshotsFolderName: String? = null,
    val autoExportEnabled: Boolean = true,
    val nextScheduledSyncText: String? = null,
    val lastBackgroundSyncSummary: String? = null,
    val includeToday: Boolean = false,
    val isExporting: Boolean = false,
    val isSyncingScreenshots: Boolean = false,
    val lastExportSummary: String? = null,
    val lastScreenshotSummary: String? = null,
    val todayGames: List<GameUsageEntry> = emptyList(),
    val yesterdayGames: List<GameUsageEntry> = emptyList(),
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val customIncluded: Set<String> = emptySet(),
    val excluded: Set<String> = emptySet(),
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val store = PreferencesStore(application)
    private val museum = MuseumSync(application)
    private val museumScreenshots = MuseumScreenshots(application, museum)
    private val nintendo = NintendoSync(application, museum)
    private val playStation = PlayStationSync(application, museum)
    private val xbox = XboxSync(application, museum)
    private var sendOnceAllowed = false
    private var xboxSignIn: XboxSync.SignIn? = null
    private val _uiState = MutableStateFlow(MainUiState())
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    fun refresh() {
        val ctx = getApplication<Application>()
        val hasAccess = UsageCollector.hasUsageAccessPermission(ctx)
        val hasMedia = ScreenshotSyncer.hasMediaPermission(ctx)
        val powerManager = ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val ignoringBattery = powerManager?.isIgnoringBatteryOptimizations(ctx.packageName) ?: true
        val treeUri = store.getExportTreeUri()
        val folderName = treeUri?.let { DocumentFile.fromTreeUri(ctx, it)?.name ?: it.lastPathSegment }
        val shotsUri = store.getScreenshotsTreeUri()
        val shotsFolderName = shotsUri?.let { DocumentFile.fromTreeUri(ctx, it)?.name ?: it.lastPathSegment }
        val customIncluded = store.getCustomIncludedPackages()
        val excluded = store.getExcludedPackages()

        _uiState.update {
            it.copy(
                hasUsageAccess = hasAccess,
                hasMediaAccess = hasMedia,
                isIgnoringBatteryOptimizations = ignoringBattery,
                museumConnected = museum.isConnected,
                museumUsername = museum.username,
                museumScreenshots = museumScreenshots.isOn,
                nintendoConnected = nintendo.isConnected,
                playStationConnected = playStation.isConnected,
                xboxConnected = xbox.isConnected,
                driveConnected = store.isDriveConnected(),
                exportFolderName = folderName,
                screenshotsFolderName = shotsFolderName,
                autoExportEnabled = store.isAutoExportEnabled(),
                lastBackgroundSyncSummary = store.getLastBackgroundSyncSummary(),
                lastExportSummary = store.getLastExportSummary(),
                lastScreenshotSummary = store.getLastScreenshotSummary(),
                customIncluded = customIncluded,
                excluded = excluded,
            )
        }

        refreshScheduleStatus()

        if (hasAccess) {
            refreshPreview(customIncluded, excluded)
        }
    }

    private fun refreshScheduleStatus() {
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val status = if (store.isAutoExportEnabled()) {
                DailyExportWorker.getScheduleStatus(ctx)
            } else {
                null
            }
            _uiState.update { it.copy(nextScheduledSyncText = status) }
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

    fun startConnectingMuseum(): Uri = museum.startConnecting()

    fun showMuseumMessage(message: String) {
        _uiState.update { it.copy(museumMessage = message) }
    }

    fun finishConnectingMuseum(link: Uri) {
        _uiState.update { it.copy(museumBusy = true, museumMessage = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val message = try {
                museum.finishConnecting(link)
                if (store.isAutoExportEnabled()) DailyExportWorker.schedule(getApplication())
                museum.sendRecent(store, includeToday = true).message
            } catch (e: Exception) {
                "Couldn't connect: ${e.message ?: "no connection"}"
            }
            _uiState.update { it.copy(museumBusy = false, museumMessage = message) }
            refresh()
        }
    }

    fun disconnectMuseum() {
        _uiState.update { it.copy(museumBusy = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val told = museum.disconnect()
            _uiState.update {
                it.copy(
                    museumBusy = false,
                    museumMessage = if (told) null else "Disconnected here. Remove this device in Museum's settings too",
                )
            }
            refresh()
        }
    }

    /** Turning it on sends the last 14 days straight away. Returns whether to ask for Photos access first. */
    fun setMuseumScreenshots(on: Boolean): Boolean {
        museum.sendsScreenshots = on
        _uiState.update { it.copy(museumScreenshots = on, museumScreenshotsMessage = null) }
        sendOnceAllowed = on && !ScreenshotSyncer.hasMediaPermission(getApplication())
        if (on && !sendOnceAllowed) sendMuseumScreenshots()
        return sendOnceAllowed
    }

    /** Android has asked about photos, whatever the answer was. */
    fun onMediaPermissionAnswered() {
        refresh()
        if (!sendOnceAllowed) return
        sendOnceAllowed = false
        sendMuseumScreenshots() // says so if it still can't see them
    }

    private fun sendMuseumScreenshots() {
        _uiState.update { it.copy(museumScreenshotsBusy = true, museumScreenshotsMessage = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val message = museumScreenshots.send(store).message
            // Unless it was turned off in the meantime.
            _uiState.update { it.copy(museumScreenshotsBusy = false, museumScreenshotsMessage = message.takeIf { museumScreenshots.isOn }) }
            refresh()
        }
    }

    fun startConnectingNintendo(): Uri = nintendo.startConnecting()

    fun showNintendoMessage(message: String) {
        _uiState.update { it.copy(nintendoMessage = message) }
    }

    fun finishConnectingNintendo(link: Uri) {
        _uiState.update { it.copy(nintendoBusy = true, nintendoMessage = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val message = try {
                nintendo.finishConnecting(link)
                if (store.isAutoExportEnabled()) DailyExportWorker.schedule(getApplication())
                nintendo.send().message
            } catch (e: NintendoSignedOutException) {
                "Nintendo didn't accept that sign-in, so try again"
            } catch (e: Exception) {
                "Couldn't connect: ${e.message ?: "no connection"}"
            }
            _uiState.update { it.copy(nintendoBusy = false, nintendoMessage = message) }
            refresh()
        }
    }

    fun disconnectNintendo() {
        nintendo.disconnect()
        _uiState.update { it.copy(nintendoConnected = false, nintendoMessage = null) }
    }

    fun startConnectingPlayStation(): Uri = playStation.startConnecting()

    fun showPlayStationMessage(message: String) {
        _uiState.update { it.copy(playStationMessage = message) }
    }

    fun finishConnectingPlayStation(link: Uri) {
        _uiState.update { it.copy(playStationBusy = true, playStationMessage = null) }
        viewModelScope.launch(Dispatchers.IO) {
            val message = try {
                playStation.finishConnecting(link)
                if (store.isAutoExportEnabled()) DailyExportWorker.schedule(getApplication())
                playStation.send().message
            } catch (e: PlayStationSignedOutException) {
                "PlayStation didn't accept that sign-in, so try again"
            } catch (e: Exception) {
                "Couldn't connect: ${e.message ?: "no connection"}"
            }
            _uiState.update { it.copy(playStationBusy = false, playStationMessage = message) }
            refresh()
        }
    }

    fun disconnectPlayStation() {
        playStation.disconnect()
        _uiState.update { it.copy(playStationConnected = false, playStationMessage = null) }
    }

    /** Opens Microsoft's sign-in page, then waits for the browser to come back from it. */
    fun connectXbox(open: (Uri) -> Unit) {
        xboxSignIn?.close() // an earlier try that was never finished
        xboxSignIn = null
        viewModelScope.launch {
            val signIn = try {
                withContext(Dispatchers.IO) { xbox.startConnecting() }
            } catch (e: IOException) {
                showXboxMessage("Couldn't start signing in, as another app is using port ${XboxApi.REDIRECT_PORT}")
                return@launch
            }
            xboxSignIn = signIn
            showXboxMessage("Waiting for you to sign in")
            open(signIn.page)
            val message = withContext(Dispatchers.IO) {
                try {
                    val code = signIn.use { it.await() }
                    _uiState.update { it.copy(xboxBusy = true, xboxMessage = null) }
                    signIn.finish(code)
                    if (store.isAutoExportEnabled()) DailyExportWorker.schedule(getApplication())
                    xbox.send().message
                } catch (e: XboxSignedOutException) {
                    "Microsoft didn't accept that sign-in, so try again"
                } catch (e: Exception) {
                    "Couldn't connect: ${e.message ?: "no connection"}"
                }
            }
            if (xboxSignIn !== signIn) return@launch // another try has replaced this one
            xboxSignIn = null
            _uiState.update { it.copy(xboxBusy = false, xboxMessage = message) }
            refresh()
        }
    }

    fun showXboxMessage(message: String) {
        _uiState.update { it.copy(xboxMessage = message) }
    }

    fun disconnectXbox() {
        xbox.disconnect()
        _uiState.update { it.copy(xboxConnected = false, xboxMessage = null) }
    }

    override fun onCleared() {
        xboxSignIn?.close()
    }

    fun connectGoogleDrive(onNeedsConsent: (IntentSender) -> Unit) {
        val ctx = getApplication<Application>()
        viewModelScope.launch {
            when (val res = DriveAuth.authorize(ctx)) {
                is DriveAuthResult.Authorized -> {
                    store.setDriveConnected(true)
                    if (store.isAutoExportEnabled()) {
                        DailyExportWorker.schedule(ctx, replaceExisting = false)
                        refreshScheduleStatus()
                    }
                    _uiState.update {
                        it.copy(driveConnected = true, driveStatusMessage = "Connected to Google Drive")
                    }
                }
                is DriveAuthResult.NeedsConsent -> onNeedsConsent(res.intentSender)
                is DriveAuthResult.Error -> {
                    _uiState.update { it.copy(driveStatusMessage = "Drive auth error: ${res.message}") }
                }
            }
        }
    }

    fun onDriveConsentResult(data: Intent?) {
        val ctx = getApplication<Application>()
        when (val res = DriveAuth.extractTokenFromIntent(ctx, data)) {
            is DriveAuthResult.Authorized -> {
                store.setDriveConnected(true)
                if (store.isAutoExportEnabled()) {
                    DailyExportWorker.schedule(ctx, replaceExisting = false)
                    refreshScheduleStatus()
                }
                _uiState.update {
                    it.copy(driveConnected = true, driveStatusMessage = "Connected to Google Drive")
                }
            }
            is DriveAuthResult.Error -> {
                _uiState.update { it.copy(driveStatusMessage = res.message) }
            }
            is DriveAuthResult.NeedsConsent -> Unit
        }
    }

    fun disconnectGoogleDrive() {
        store.setDriveConnected(false)
        _uiState.update { it.copy(driveConnected = false, driveStatusMessage = "Disconnected") }
    }

    fun loadInstalledApps() {
        val ctx = getApplication<Application>()
        viewModelScope.launch(Dispatchers.IO) {
            val apps = UsageCollector.listInstalledApps(ctx)
            _uiState.update { it.copy(installedApps = apps) }
        }
    }

    fun onUsageFolderSelected(uri: Uri) {
        val ctx = getApplication<Application>()
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, flags) }
        store.setExportTreeUri(uri)
        if (store.isAutoExportEnabled()) DailyExportWorker.schedule(ctx)
        refresh()
    }

    fun onScreenshotsFolderSelected(uri: Uri) {
        val ctx = getApplication<Application>()
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { ctx.contentResolver.takePersistableUriPermission(uri, flags) }
        store.setScreenshotsTreeUri(uri)
        if (store.isAutoExportEnabled()) DailyExportWorker.schedule(ctx)
        refresh()
    }

    fun setAutoExport(enabled: Boolean) {
        val ctx = getApplication<Application>()
        store.setAutoExportEnabled(enabled)
        if (enabled && (museum.isConnected || store.isDriveConnected() || store.getExportTreeUri() != null || store.getScreenshotsTreeUri() != null)) {
            DailyExportWorker.schedule(ctx, replaceExisting = true)
        } else {
            DailyExportWorker.cancel(ctx)
        }
        _uiState.update { it.copy(autoExportEnabled = enabled) }
        refreshScheduleStatus()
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

    fun exportUsageNow(daysBack: Int = 30, onNeedsConsent: (IntentSender) -> Unit = {}) {
        val ctx = getApplication<Application>()
        val useDrive = store.isDriveConnected()
        val treeUri = store.getExportTreeUri()
        if (!museum.isConnected && !useDrive && treeUri == null) return

        _uiState.update { it.copy(isExporting = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val museumSummary = if (museum.isConnected) {
                museum.sendRecent(store, includeToday = _uiState.value.includeToday).message
            } else {
                null
            }
            val nintendoSummary = if (museum.isConnected && nintendo.isConnected) nintendo.send().message else null
            val playStationSummary = if (museum.isConnected && playStation.isConnected) playStation.send().message else null
            val xboxSummary = if (museum.isConnected && xbox.isConnected) xbox.send().message else null
            val otherSummary = if (useDrive) {
                when (val auth = DriveAuth.authorize(ctx)) {
                    is DriveAuthResult.Authorized -> {
                        val res = DriveUploader.uploadRecentUsage(
                            context = ctx,
                            accessToken = auth.accessToken,
                            daysBack = daysBack,
                            includeToday = _uiState.value.includeToday,
                            includedPackages = store.getCustomIncludedPackages(),
                            excludedPackages = store.getExcludedPackages(),
                        )
                        if (res.error != null) {
                            "Drive usage upload failed: ${res.error}"
                        } else {
                            "Uploaded ${res.filesWritten} day(s) (${res.totalMinutes}m) to Drive/GamelogUsage (${res.exportedAtIso.take(16).replace('T', ' ')} UTC)"
                        }
                    }
                    is DriveAuthResult.NeedsConsent -> {
                        onNeedsConsent(auth.intentSender)
                        "Google Drive consent required"
                    }
                    is DriveAuthResult.Error -> "Drive auth failed: ${auth.message}"
                }
            } else if (treeUri != null) {
                val res = UsageExporter.exportRecentDays(
                    context = ctx,
                    treeUri = treeUri,
                    daysBack = daysBack,
                    includeToday = _uiState.value.includeToday,
                    includedPackages = store.getCustomIncludedPackages(),
                    excludedPackages = store.getExcludedPackages(),
                )
                if (res.error != null) {
                    "Usage export failed: ${res.error}"
                } else {
                    "Exported ${res.filesWritten} day(s), ${res.totalMinutes}m locally (${res.exportedAtIso.take(16).replace('T', ' ')} UTC)"
                }
            } else {
                null
            }

            val summary = listOfNotNull(museumSummary, nintendoSummary, playStationSummary, xboxSummary, otherSummary).joinToString("\n")
            store.setLastExportSummary(summary)
            _uiState.update {
                it.copy(
                    isExporting = false,
                    lastExportSummary = summary,
                    museumConnected = museum.isConnected,
                    museumUsername = museum.username,
                    museumScreenshots = museumScreenshots.isOn,
                    nintendoConnected = nintendo.isConnected,
                    playStationConnected = playStation.isConnected,
                    xboxConnected = xbox.isConnected,
                )
            }
        }
    }

    fun syncScreenshotsNow(onNeedsConsent: (IntentSender) -> Unit = {}) {
        val ctx = getApplication<Application>()
        val useDrive = store.isDriveConnected()
        val shotsUri = store.getScreenshotsTreeUri()
        val useMuseum = museumScreenshots.isOn
        if (!useMuseum && !useDrive && shotsUri == null) return

        _uiState.update { it.copy(isSyncingScreenshots = true) }
        viewModelScope.launch(Dispatchers.IO) {
            val museumSummary = if (useMuseum) museumScreenshots.send(store).message else null
            val otherSummary = if (useDrive) {
                when (val auth = DriveAuth.authorize(ctx)) {
                    is DriveAuthResult.Authorized -> {
                        val res = DriveUploader.uploadRecentScreenshots(
                            context = ctx,
                            accessToken = auth.accessToken,
                            store = store,
                            daysBack = 14,
                        )
                        if (res.error != null) {
                            "Drive screenshot upload failed: ${res.error}"
                        } else {
                            "Uploaded ${res.copiedCount} new screenshot(s) to Drive/GamelogScreenshots (${res.matchedTotal} matched, ${res.syncedAtIso.take(16).replace('T', ' ')} UTC)"
                        }
                    }
                    is DriveAuthResult.NeedsConsent -> {
                        onNeedsConsent(auth.intentSender)
                        "Google Drive consent required"
                    }
                    is DriveAuthResult.Error -> "Drive auth failed: ${auth.message}"
                }
            } else if (shotsUri != null) {
                val res = ScreenshotSyncer.syncGameScreenshots(
                    context = ctx,
                    destTreeUri = shotsUri,
                    store = store,
                    daysBack = 14,
                )
                if (res.error != null) {
                    "Screenshot sync failed: ${res.error}"
                } else {
                    "Copied ${res.copiedCount} new screenshot(s) locally (${res.matchedTotal} matched, ${res.syncedAtIso.take(16).replace('T', ' ')} UTC)"
                }
            } else {
                null
            }

            val summary = listOfNotNull(museumSummary, otherSummary).joinToString("\n")
            store.setLastScreenshotSummary(summary)
            _uiState.update {
                it.copy(
                    isSyncingScreenshots = false,
                    lastScreenshotSummary = summary,
                    museumConnected = museum.isConnected,
                    museumUsername = museum.username,
                    museumScreenshots = museumScreenshots.isOn,
                )
            }
        }
    }
}
