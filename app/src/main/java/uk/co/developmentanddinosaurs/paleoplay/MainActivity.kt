package uk.co.developmentanddinosaurs.paleoplay

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import uk.co.developmentanddinosaurs.paleoplay.data.NintendoApi
import uk.co.developmentanddinosaurs.paleoplay.data.PlayStationApi
import uk.co.developmentanddinosaurs.paleoplay.data.ScreenshotSyncer
import uk.co.developmentanddinosaurs.paleoplay.ui.MainViewModel
import uk.co.developmentanddinosaurs.paleoplay.ui.PaleoplayScreen
import uk.co.developmentanddinosaurs.paleoplay.worker.DailyExportWorker

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    private val mediaPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.onMediaPermissionAnswered()
    }

    private val driveConsentLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        viewModel.onDriveConsentResult(result.data)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleLink(intent)
        setContent {
            val darkTheme = isSystemInDarkTheme()
            val colorScheme = when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                    val ctx = LocalContext.current
                    if (darkTheme) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
                }
                darkTheme -> darkColorScheme()
                else -> lightColorScheme()
            }

            MaterialTheme(colorScheme = colorScheme) {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                val launchConsent: (android.content.IntentSender) -> Unit = { sender ->
                    driveConsentLauncher.launch(IntentSenderRequest.Builder(sender).build())
                }
                PaleoplayScreen(
                    state = state,
                    onRequestUsageAccess = {
                        startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    },
                    onRequestMediaAccess = {
                        mediaPermissionLauncher.launch(ScreenshotSyncer.requiredPermission())
                    },
                    onRequestIgnoreBatteryOptimizations = {
                        val direct = Intent(
                            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                            Uri.parse("package:$packageName"),
                        )
                        runCatching { startActivity(direct) }.onFailure {
                            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                        }
                    },
                    onConnectMuseum = { openMuseum(viewModel.startConnectingMuseum()) },
                    onDisconnectMuseum = viewModel::disconnectMuseum,
                    onToggleMuseumScreenshots = { on ->
                        if (viewModel.setMuseumScreenshots(on)) {
                            mediaPermissionLauncher.launch(ScreenshotSyncer.requiredPermission())
                        }
                    },
                    onConnectNintendo = { openNintendo(viewModel.startConnectingNintendo()) },
                    onDisconnectNintendo = viewModel::disconnectNintendo,
                    onConnectPlayStation = { openPlayStation(viewModel.startConnectingPlayStation()) },
                    onDisconnectPlayStation = viewModel::disconnectPlayStation,
                    onConnectXbox = { viewModel.connectXbox(::openXbox) },
                    onDisconnectXbox = viewModel::disconnectXbox,
                    onConnectDrive = { viewModel.connectGoogleDrive(launchConsent) },
                    onDisconnectDrive = viewModel::disconnectGoogleDrive,
                    onToggleAutoExport = viewModel::setAutoExport,
                    onToggleIncludeToday = viewModel::setIncludeToday,
                    onExportUsageNow = { viewModel.exportUsageNow(onNeedsConsent = launchConsent) },
                    onSyncScreenshotsNow = { viewModel.syncScreenshotsNow(onNeedsConsent = launchConsent) },
                    onRefresh = viewModel::refresh,
                    onOpenAppFilter = viewModel::loadInstalledApps,
                    onToggleAppTracked = viewModel::toggleAppTracked,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleLink(intent)
    }

    private fun handleLink(intent: Intent?) {
        val link = intent?.data ?: return
        when (link.scheme) {
            "rexremix-museum" -> viewModel.finishConnectingMuseum(link)
            NintendoApi.REDIRECT_SCHEME -> viewModel.finishConnectingNintendo(link)
            PlayStationApi.REDIRECT_SCHEME -> viewModel.finishConnectingPlayStation(link)
        }
    }

    private fun openMuseum(page: Uri) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, page)) }
            .onFailure { viewModel.showMuseumMessage("Install a web browser to connect Museum") }
    }

    private fun openNintendo(page: Uri) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, page)) }
            .onFailure { viewModel.showNintendoMessage("Install a web browser to connect Nintendo") }
    }

    private fun openPlayStation(page: Uri) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, page)) }
            .onFailure { viewModel.showPlayStationMessage("Install a web browser to connect PlayStation") }
    }

    private fun openXbox(page: Uri) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, page)) }
            .onFailure { viewModel.showXboxMessage("Install a web browser to connect Xbox") }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
        DailyExportWorker.catchUp(applicationContext)
    }
}
