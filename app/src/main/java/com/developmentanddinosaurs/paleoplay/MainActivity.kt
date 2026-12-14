package com.developmentanddinosaurs.paleoplay

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
import com.developmentanddinosaurs.paleoplay.data.ScreenshotSyncer
import com.developmentanddinosaurs.paleoplay.ui.MainViewModel
import com.developmentanddinosaurs.paleoplay.ui.PaleoplayScreen

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    private val usageFolderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            viewModel.onUsageFolderSelected(uri)
        }
    }

    private val screenshotsFolderPicker = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            viewModel.onScreenshotsFolderSelected(uri)
        }
    }

    private val mediaPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.refresh()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
                PaleoplayScreen(
                    state = state,
                    onRequestUsageAccess = {
                        startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                    },
                    onRequestMediaAccess = {
                        mediaPermissionLauncher.launch(ScreenshotSyncer.requiredPermission())
                    },
                    onPickUsageFolder = { usageFolderPicker.launch(null) },
                    onPickScreenshotsFolder = { screenshotsFolderPicker.launch(null) },
                    onToggleAutoExport = viewModel::setAutoExport,
                    onToggleIncludeToday = viewModel::setIncludeToday,
                    onExportUsageNow = { viewModel.exportUsageNow() },
                    onSyncScreenshotsNow = viewModel::syncScreenshotsNow,
                    onRefresh = viewModel::refresh,
                    onOpenAppFilter = viewModel::loadInstalledApps,
                    onToggleAppTracked = viewModel::toggleAppTracked,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        viewModel.refresh()
    }
}
