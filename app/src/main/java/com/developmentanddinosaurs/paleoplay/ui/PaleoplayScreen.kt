package com.developmentanddinosaurs.paleoplay.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.developmentanddinosaurs.paleoplay.data.GameUsageEntry
import com.developmentanddinosaurs.paleoplay.data.InstalledAppInfo

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaleoplayScreen(
    state: MainUiState,
    onRequestUsageAccess: () -> Unit,
    onRequestMediaAccess: () -> Unit,
    onPickUsageFolder: () -> Unit,
    onPickScreenshotsFolder: () -> Unit,
    onToggleAutoExport: (Boolean) -> Unit,
    onToggleIncludeToday: (Boolean) -> Unit,
    onExportUsageNow: () -> Unit,
    onSyncScreenshotsNow: () -> Unit,
    onRefresh: () -> Unit,
    onOpenAppFilter: () -> Unit,
    onToggleAppTracked: (InstalledAppInfo, Boolean) -> Unit,
) {
    var showAppDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Paleoplay") },
                actions = {
                    IconButton(onClick = onRefresh) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh")
                    }
                    IconButton(onClick = {
                        onOpenAppFilter()
                        showAppDialog = true
                    }) {
                        Icon(Icons.Default.Tune, contentDescription = "Manage tracked apps")
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                SetupCard(
                    state = state,
                    onRequestUsageAccess = onRequestUsageAccess,
                    onRequestMediaAccess = onRequestMediaAccess,
                    onPickUsageFolder = onPickUsageFolder,
                    onPickScreenshotsFolder = onPickScreenshotsFolder,
                    onToggleAutoExport = onToggleAutoExport,
                )
            }

            item {
                ExportCard(
                    state = state,
                    onToggleIncludeToday = onToggleIncludeToday,
                    onExportUsageNow = onExportUsageNow,
                    onSyncScreenshotsNow = onSyncScreenshotsNow,
                )
            }

            if (state.hasUsageAccess) {
                item {
                    PlaytimePreviewCard(title = "Today", games = state.todayGames)
                }
                item {
                    PlaytimePreviewCard(title = "Yesterday", games = state.yesterdayGames)
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }

    if (showAppDialog) {
        TrackedAppsDialog(
            apps = state.installedApps,
            customIncluded = state.customIncluded,
            excluded = state.excluded,
            onToggle = onToggleAppTracked,
            onDismiss = { showAppDialog = false },
        )
    }
}

@Composable
private fun SetupCard(
    state: MainUiState,
    onRequestUsageAccess: () -> Unit,
    onRequestMediaAccess: () -> Unit,
    onPickUsageFolder: () -> Unit,
    onPickScreenshotsFolder: () -> Unit,
    onToggleAutoExport: (Boolean) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Setup", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

            PermissionRow(
                title = "Usage Access",
                subtitle = if (state.hasUsageAccess) "Granted" else "Required to read game playtime",
                granted = state.hasUsageAccess,
                onGrant = onRequestUsageAccess,
            )

            HorizontalDivider()

            FolderRow(
                icon = Icons.Default.Folder,
                title = "Usage Export Folder",
                folderName = state.exportFolderName,
                onPick = onPickUsageFolder,
            )

            HorizontalDivider()

            PermissionRow(
                title = "Photos Access",
                subtitle = if (state.hasMediaAccess) "Granted" else "Required to filter game screenshots",
                granted = state.hasMediaAccess,
                onGrant = onRequestMediaAccess,
            )

            HorizontalDivider()

            FolderRow(
                icon = Icons.Default.PhotoLibrary,
                title = "Screenshots Folder",
                folderName = state.screenshotsFolderName,
                onPick = onPickScreenshotsFolder,
            )

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Nightly Auto-Sync", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Exports usage & copies game screenshots around 01:00",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = state.autoExportEnabled, onCheckedChange = onToggleAutoExport)
            }
        }
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    onGrant: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f),
        ) {
            Icon(
                imageVector = if (granted) Icons.Default.CheckCircle else Icons.Default.Warning,
                contentDescription = null,
                tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
            )
            Column {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (!granted) {
            OutlinedButton(onClick = onGrant) {
                Text("Grant")
            }
        }
    }
}

@Composable
private fun FolderRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    folderName: String?,
    onPick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Column {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                Text(
                    folderName ?: "Not selected",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        OutlinedButton(onClick = onPick) {
            Text(if (folderName == null) "Choose" else "Change")
        }
    }
}

@Composable
private fun ExportCard(
    state: MainUiState,
    onToggleIncludeToday: (Boolean) -> Unit,
    onExportUsageNow: () -> Unit,
    onSyncScreenshotsNow: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Sync Now", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = state.includeToday, onCheckedChange = onToggleIncludeToday)
                Text("Include today in usage export (partial day)", style = MaterialTheme.typography.bodyMedium)
            }

            Button(
                onClick = onExportUsageNow,
                enabled = state.hasUsageAccess && state.exportFolderName != null && !state.isExporting,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (state.isExporting) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text("Export Playtime (Last 30 Days)")
                }
            }

            state.lastExportSummary?.let { summary ->
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OutlinedButton(
                onClick = onSyncScreenshotsNow,
                enabled = state.hasMediaAccess && state.screenshotsFolderName != null && !state.isSyncingScreenshots,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (state.isSyncingScreenshots) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text("Copy Game Screenshots (Last 14 Days)")
                }
            }

            state.lastScreenshotSummary?.let { summary ->
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PlaytimePreviewCard(
    title: String,
    games: List<GameUsageEntry>,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (games.isEmpty()) {
                Text(
                    "No game playtime recorded.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                games.forEach { game ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                game.appName,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                game.packageName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(
                            formatMinutes(game.minutes),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TrackedAppsDialog(
    apps: List<InstalledAppInfo>,
    customIncluded: Set<String>,
    excluded: Set<String>,
    onToggle: (InstalledAppInfo, Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val filtered = remember(apps, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) apps
        else apps.filter {
            it.appName.lowercase().contains(q) || it.packageName.lowercase().contains(q)
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tracked Apps") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Filter apps") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                LazyColumn(modifier = Modifier.height(360.dp)) {
                    items(filtered, key = { it.packageName }) { app ->
                        val tracked = if (app.isDetectedGame) {
                            app.packageName !in excluded
                        } else {
                            app.packageName in customIncluded
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = tracked,
                                onCheckedChange = { onToggle(app, it) },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    app.appName + if (app.isDetectedGame) " (Game)" else "",
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    app.packageName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        },
    )
}

private fun formatMinutes(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return if (h > 0) "${h}h ${m}m" else "${m}m"
}
