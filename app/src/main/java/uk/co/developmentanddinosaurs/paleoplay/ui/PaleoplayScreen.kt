package uk.co.developmentanddinosaurs.paleoplay.ui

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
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
import uk.co.developmentanddinosaurs.paleoplay.data.GameUsageEntry
import uk.co.developmentanddinosaurs.paleoplay.data.InstalledAppInfo

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PaleoplayScreen(
    state: MainUiState,
    onRequestUsageAccess: () -> Unit,
    onRequestMediaAccess: () -> Unit,
    onRequestIgnoreBatteryOptimizations: () -> Unit,
    onConnectMuseum: () -> Unit,
    onDisconnectMuseum: () -> Unit,
    onToggleMuseumScreenshots: (Boolean) -> Unit,
    onConnectNintendo: () -> Unit,
    onDisconnectNintendo: () -> Unit,
    onConnectPlayStation: () -> Unit,
    onDisconnectPlayStation: () -> Unit,
    onConnectXbox: () -> Unit,
    onDisconnectXbox: () -> Unit,
    onConnectDrive: () -> Unit,
    onDisconnectDrive: () -> Unit,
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
                    onRequestIgnoreBatteryOptimizations = onRequestIgnoreBatteryOptimizations,
                    onConnectMuseum = onConnectMuseum,
                    onDisconnectMuseum = onDisconnectMuseum,
                    onToggleMuseumScreenshots = onToggleMuseumScreenshots,
                    onConnectNintendo = onConnectNintendo,
                    onDisconnectNintendo = onDisconnectNintendo,
                    onConnectPlayStation = onConnectPlayStation,
                    onDisconnectPlayStation = onDisconnectPlayStation,
                    onConnectXbox = onConnectXbox,
                    onDisconnectXbox = onDisconnectXbox,
                    onConnectDrive = onConnectDrive,
                    onDisconnectDrive = onDisconnectDrive,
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
    onRequestIgnoreBatteryOptimizations: () -> Unit,
    onConnectMuseum: () -> Unit,
    onDisconnectMuseum: () -> Unit,
    onToggleMuseumScreenshots: (Boolean) -> Unit,
    onConnectNintendo: () -> Unit,
    onDisconnectNintendo: () -> Unit,
    onConnectPlayStation: () -> Unit,
    onDisconnectPlayStation: () -> Unit,
    onConnectXbox: () -> Unit,
    onDisconnectXbox: () -> Unit,
    onConnectDrive: () -> Unit,
    onDisconnectDrive: () -> Unit,
    onToggleAutoExport: (Boolean) -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Setup", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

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
                        imageVector = if (state.museumConnected) Icons.Default.CloudDone else Icons.Default.CloudOff,
                        contentDescription = null,
                        tint = if (state.museumConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column {
                        Text("Museum", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            if (state.museumConnected) "Sending playtime to @${state.museumUsername}"
                            else "Connect to send playtime to your game log",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        state.museumMessage?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
                if (state.museumBusy) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else if (state.museumConnected) {
                    TextButton(onClick = onDisconnectMuseum) { Text("Disconnect") }
                } else {
                    OutlinedButton(onClick = onConnectMuseum) { Text("Connect") }
                }
            }

            if (state.museumConnected) {
                HorizontalDivider()
                MuseumScreenshotsRow(
                    on = state.museumScreenshots,
                    busy = state.museumScreenshotsBusy,
                    message = state.museumScreenshotsMessage,
                    onToggle = onToggleMuseumScreenshots,
                )
                HorizontalDivider()
                UnofficialRow(
                    name = "Nintendo Switch (unofficial)",
                    connected = state.nintendoConnected,
                    busy = state.nintendoBusy,
                    message = state.nintendoMessage,
                    warningTitle = "This could put your Nintendo account at risk",
                    warning = NINTENDO_WARNING,
                    onConnect = onConnectNintendo,
                    onDisconnect = onDisconnectNintendo,
                )
                HorizontalDivider()
                UnofficialRow(
                    name = "PlayStation (unofficial)",
                    connected = state.playStationConnected,
                    busy = state.playStationBusy,
                    message = state.playStationMessage,
                    warningTitle = "This could put your PlayStation account at risk",
                    warning = PLAYSTATION_WARNING,
                    onConnect = onConnectPlayStation,
                    onDisconnect = onDisconnectPlayStation,
                )
                HorizontalDivider()
                UnofficialRow(
                    name = "Xbox (unofficial)",
                    connected = state.xboxConnected,
                    busy = state.xboxBusy,
                    message = state.xboxMessage,
                    warningTitle = "This could put your Microsoft account at risk",
                    warning = XBOX_WARNING,
                    onConnect = onConnectXbox,
                    onDisconnect = onDisconnectXbox,
                )
            }

            HorizontalDivider()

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
                        imageVector = if (state.driveConnected) Icons.Default.CloudDone else Icons.Default.CloudOff,
                        contentDescription = null,
                        tint = if (state.driveConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column {
                        Text("Google Drive", style = MaterialTheme.typography.bodyLarge)
                        Text(
                            state.driveStatusMessage
                                ?: if (state.driveConnected) "Uploads to GamelogUsage & GamelogScreenshots"
                                else "Optional, for a Paleoplay site of your own",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (state.driveConnected) {
                    TextButton(onClick = onDisconnectDrive) { Text("Disconnect") }
                } else {
                    OutlinedButton(onClick = onConnectDrive) { Text("Connect") }
                }
            }

            HorizontalDivider()

            PermissionRow(
                title = "Usage Access",
                subtitle = if (state.hasUsageAccess) "Granted" else "Required to read game playtime",
                granted = state.hasUsageAccess,
                onGrant = onRequestUsageAccess,
            )

            HorizontalDivider()

            // Playtime alone doesn't need photos.
            if (state.museumScreenshots || state.driveConnected || state.screenshotsFolderName != null) {
                PermissionRow(
                    title = "Photos Access",
                    subtitle = if (state.hasMediaAccess) "Granted" else "Required to filter game screenshots",
                    granted = state.hasMediaAccess,
                    onGrant = onRequestMediaAccess,
                )

                HorizontalDivider()
            }

            PermissionRow(
                title = "Background Battery",
                subtitle = if (state.isIgnoringBatteryOptimizations) {
                    "Unrestricted"
                } else {
                    "Recommended so syncs aren't held back"
                },
                granted = state.isIgnoringBatteryOptimizations,
                actionLabel = "Allow",
                onGrant = onRequestIgnoreBatteryOptimizations,
            )

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Auto-Sync", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        state.nextScheduledSyncText ?: "Syncs every few hours",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    state.lastBackgroundSyncSummary?.let { lastBg ->
                        Text(
                            lastBg,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Switch(checked = state.autoExportEnabled, onCheckedChange = onToggleAutoExport)
            }
        }
    }
}

@Composable
private fun MuseumScreenshotsRow(on: Boolean, busy: Boolean, message: String?, onToggle: (Boolean) -> Unit) {
    var showDetails by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Game screenshots", style = MaterialTheme.typography.bodyLarge)
            Text(
                when {
                    busy -> "Sending the last 14 days to Museum"
                    on -> "Sending new ones to Museum automatically"
                    else -> "Optional. Adds them to your game log"
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            message?.takeIf { on }?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.padding(end = 12.dp).size(18.dp), strokeWidth = 2.dp)
        }
        Switch(checked = on, onCheckedChange = { if (it) showDetails = true else onToggle(false) })
    }

    if (showDetails) {
        AlertDialog(
            onDismissRequest = { showDetails = false },
            title = { Text("Send game screenshots to Museum?") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    SCREENSHOT_DETAILS.forEach { Text(it) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showDetails = false
                    onToggle(true)
                }) { Text("Turn on") }
            },
            dismissButton = {
                TextButton(onClick = { showDetails = false }) { Text("Cancel") }
            },
        )
    }
}

private val SCREENSHOT_DETAILS = listOf(
    "This sends screenshots of your tracked games from the last 14 days straight away, then new ones as you take them, within a few hours. Other photos and screenshots stay on this device.",
    "Screenshots show everything that was on screen, such as messages and other players' names. If your Museum profile is public, anyone can see them.",
    "You can delete any of them from Museum, and the app won't send those again.",
)

private val NINTENDO_WARNING = listOf(
    "Nintendo doesn't offer a way for other apps to read your play history. This uses the private service behind its own Nintendo Store app.",
    "That may break Nintendo's terms. Nintendo can suspend or close accounts that break them, and you could lose the games you've bought.",
    "You sign in on Nintendo's website, so this app never sees your password. It keeps a sign-in key, encrypted, on this device. The key also covers your Nintendo profile and email address, but the app doesn't read those.",
    "Museum gets your Switch games, playtime and the dates you played. It doesn't get the key.",
    "This app isn't made or approved by Nintendo, and it may stop working at any time.",
)

private val PLAYSTATION_WARNING = listOf(
    "PlayStation doesn't offer a way for other apps to read your play history. This uses the private service behind the PlayStation App, and identifies itself as that app to do so.",
    "That may break PlayStation's terms. Sony can suspend accounts that break them, and you could lose access to the games you've bought.",
    "You sign in on Sony's website, so this app never sees your password. It keeps a sign-in key, encrypted, on this device. The key also covers your profile, friends and messages, but the app doesn't read those.",
    "Museum gets your PS4 and PS5 games, playtime, when you first and last played each one, and your trophies, including PS3 and PS Vita ones. That may include games you've hidden on PlayStation, though not from your trophy list. It doesn't get the key.",
    "If your device asks which app to open after you sign in, choose Paleoplay. You may have to sign in again every couple of months.",
    "This app isn't made or approved by Sony, and it may stop working at any time.",
)

private val XBOX_WARNING = listOf(
    "Microsoft doesn't offer an open way for other apps to read your play history. This signs in with a registration shared by OpenXbox, an open source project, so Microsoft's page will name \"OpenXbox WebAPI\".",
    "That may break Microsoft's terms. Microsoft can suspend accounts that break them, and you could lose access to your games and anything else on that account, such as email.",
    "You sign in on Microsoft's website, so this app never sees your password. It keeps a sign-in key, encrypted, on this device. The key also covers your Xbox profile, friends and messages, but the app doesn't read those.",
    "Museum gets your Xbox and PC games, achievements, when you last played each one, and playtime where Xbox has it. Xbox 360 games have no playtime. It doesn't get the key.",
    "If you also use Steam, connect that to Museum first, so games on both aren't counted twice.",
    "After you sign in, come back to this app, even if the page is still loading.",
    "This app isn't made or approved by Microsoft or OpenXbox, and it may stop working at any time.",
)

@Composable
private fun UnofficialRow(
    name: String,
    connected: Boolean,
    busy: Boolean,
    message: String?,
    warningTitle: String,
    warning: List<String>,
    onConnect: () -> Unit,
    onDisconnect: () -> Unit,
) {
    var showWarning by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = if (connected) Icons.Default.CloudDone else Icons.Default.CloudOff,
            contentDescription = null,
            tint = if (connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(
                if (connected) "Sending play history to Museum" else "Optional. Read the warning before you connect",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            message?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        } else if (connected) {
            TextButton(onClick = onDisconnect) { Text("Disconnect") }
        } else {
            OutlinedButton(onClick = { showWarning = true }) { Text("Connect") }
        }
    }

    if (showWarning) {
        AlertDialog(
            onDismissRequest = { showWarning = false },
            icon = { Icon(Icons.Default.Warning, contentDescription = null) },
            title = { Text(warningTitle) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    warning.forEach { Text(it) }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showWarning = false
                    onConnect()
                }) { Text("Accept the risk") }
            },
            dismissButton = {
                TextButton(onClick = { showWarning = false }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun PermissionRow(
    title: String,
    subtitle: String,
    granted: Boolean,
    actionLabel: String = "Grant",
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
                Text(actionLabel)
            }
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
    val hasUsageTarget = state.museumConnected || state.driveConnected || state.exportFolderName != null
    val canUploadUsage = (state.hasUsageAccess && hasUsageTarget || state.nintendoConnected || state.playStationConnected || state.xboxConnected) && !state.isExporting
    val hasShotsTarget = state.museumScreenshots || state.driveConnected || state.screenshotsFolderName != null
    val canUploadShots = state.hasMediaAccess && hasShotsTarget && !state.isSyncingScreenshots

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("Sync Now", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)

            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = state.includeToday, onCheckedChange = onToggleIncludeToday)
                Text("Include today in playtime upload (partial day)", style = MaterialTheme.typography.bodyMedium)
            }

            Button(
                onClick = onExportUsageNow,
                enabled = canUploadUsage,
                modifier = Modifier.fillMaxWidth(),
            ) {
                if (state.isExporting) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text("Upload Playtime")
                }
            }

            state.lastExportSummary?.let { summary ->
                Text(
                    summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (hasShotsTarget) {
                OutlinedButton(
                    onClick = onSyncScreenshotsNow,
                    enabled = canUploadShots,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (state.isSyncingScreenshots) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    } else {
                        Text("Upload Game Screenshots (Last 14 Days)")
                    }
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
