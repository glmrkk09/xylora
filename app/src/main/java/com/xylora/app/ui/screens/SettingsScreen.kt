package com.xylora.app.ui.screens

import android.content.Intent
import androidx.compose.material.icons.outlined.SportsEsports
import androidx.compose.material.icons.outlined.AddLink
import androidx.compose.material.icons.outlined.AllInclusive
import androidx.compose.material.icons.outlined.AltRoute
import androidx.compose.material.icons.outlined.Animation
import androidx.compose.material.icons.outlined.Autorenew
import androidx.compose.material.icons.outlined.BlurOff
import androidx.compose.material.icons.outlined.BugReport
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Code
import androidx.compose.material.icons.outlined.Cookie
import androidx.compose.material.icons.outlined.DarkMode
import androidx.compose.material.icons.outlined.DeleteSweep
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.FormatQuote
import androidx.compose.material.icons.outlined.Gavel
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.Logout
import androidx.compose.material.icons.outlined.ManageSearch
import androidx.compose.material.icons.outlined.OpenInNew
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Repeat
import androidx.compose.material.icons.outlined.Restore
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.StopCircle
import androidx.compose.material.icons.outlined.Storage
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.items
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.AppLog
import com.xylora.app.data.backup.BackupManager
import com.xylora.app.BuildConfig
import com.xylora.app.data.prefs.AppSettings
import com.xylora.app.di.AppGraph
import com.xylora.app.ui.components.CategoryChip
import com.xylora.app.ui.components.IosSwitch
import com.xylora.app.ui.theme.LocalXyloraAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import com.xylora.app.ui.theme.accentFor
import com.xylora.app.update.AppUpdater
import com.xylora.app.update.ToolsUpdater
import com.xylora.app.update.UpdateWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun SettingsScreen(
    graph: AppGraph,
    onBack: () -> Unit,
    onOpenErrorLog: () -> Unit,
    onOpenAccount: () -> Unit,
    onOpenParty: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accent = LocalXyloraAccent.current
    val settings by graph.prefs.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val updateState by AppUpdater.state.collectAsStateWithLifecycle()
    val proxyStatus by graph.rotator.status.collectAsStateWithLifecycle(
        initialValue = com.xylora.app.data.network.ProxyStatus()
    )

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            scope.launch { graph.prefs.setDownloadFolder(uri.toString()) }
        }
    }

    val backupSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val ok = runCatching { BackupManager.export(context, graph, uri) }
                    .onFailure { AppLog.error("Backup", "export failed: ${it.message}") }
                    .isSuccess
                graph.messages.emit(if (ok) "Backup saved" else "Backup failed")
            }
        }
    }
    val backupOpener = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            scope.launch {
                val ok = runCatching { BackupManager.restore(context, graph, uri) }
                    .onFailure { AppLog.error("Backup", "restore failed: ${it.message}") }
                    .isSuccess
                graph.messages.emit(if (ok) "Backup restored" else "Couldn't restore that file")
            }
        }
    }

    var clientsInfo by remember { mutableStateOf("") }
    var authDialog by remember { mutableStateOf<String?>(null) }
    var authInput by remember { mutableStateOf("") }
    var licenseFile by rememberSaveable { mutableStateOf<String?>(null) }
    fun openLink(url: String) {
        runCatching {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
    var proxyDialog by remember { mutableStateOf(false) }
    var proxyInput by remember { mutableStateOf("") }
    fun refreshClientsInfo() {
        scope.launch {
            val fetchedAt = graph.prefs.clientsFetchedAt()
            val list = graph.clients.clients()
            val whenText = if (fetchedAt > 0) java.text.DateFormat.getDateTimeInstance().format(java.util.Date(fetchedAt)) else "bundled defaults"
            clientsInfo = "${list.size} clients • updated $whenText" + (graph.clients.lastRefreshError?.let { " • last error: $it" } ?: "")
        }
    }
    LaunchedEffect(Unit) { refreshClientsInfo() }

    var openName by rememberSaveable { mutableStateOf<String?>(null) }
    var query by rememberSaveable { mutableStateOf("") }
    val page = SettingsPage.entries.firstOrNull { it.name == openName }
    BackHandler(enabled = page != null) { openName = null }
    // Each page starts at the top; the hub keeps its own scroll position.
    val hubList = rememberLazyListState()
    val pageList = remember(openName) { LazyListState() }

    LazyColumn(
        state = if (page == null) hubList else pageList,
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(bottom = 160.dp)
    ) {
        item(key = "header") {
            SettingsHeader(page?.title ?: "Settings") { if (page != null) openName = null else onBack() }
        }

        if (page == null) {
            item(key = "search") { SearchField(query) { query = it } }
            val words = query.trim().lowercase().split(' ').filter { it.isNotEmpty() }
            if (words.isNotEmpty()) {
                item(key = "results") {
                    val found = searchIndex.filter { entry ->
                        val text = "${entry.first} ${entry.second.title}".lowercase()
                        words.all { it in text }
                    }
                    Spacer(Modifier.height(16.dp))
                    if (found.isEmpty()) {
                        Text(
                            "No settings match “${query.trim()}”",
                            style = MaterialTheme.typography.bodyMedium,
                            color = VPalette.TextSecondary,
                            modifier = Modifier.padding(horizontal = 20.dp)
                        )
                    } else {
                        Card {
                            found.forEach { (name, target) ->
                                ActionRow(target.icon, name, target.title) { query = ""; openName = target.name }
                            }
                        }
                    }
                }
            } else {
                item(key = "people") {
                    Spacer(Modifier.height(24.dp))
                    Card {
                        ActionRow(
                            Icons.Outlined.Person, "Account & integrations",
                            if (settings.signedIn) "Signed in" else "Not signed in", onOpenAccount
                        )
                        ActionRow(Icons.Outlined.Group, "Listen together", "Share a code and play the same music, in time", onOpenParty)
                    }
                }
                item(key = "groups") {
                    listOf(
                        "Audio" to listOf(SettingsPage.Playback, SettingsPage.Downloads, SettingsPage.Sources, SettingsPage.Rotation),
                        "Look" to listOf(SettingsPage.Appearance),
                        "App" to listOf(SettingsPage.Updates, SettingsPage.Data, SettingsPage.About)
                    ).forEach { (label, pages) ->
                        SectionLabel(label)
                        Card {
                            pages.forEach { target ->
                                ActionRow(target.icon, target.title, target.summary) { openName = target.name }
                            }
                        }
                    }
                }
            }
        }

        if (page == SettingsPage.Playback) {
            item(key = "page-Playback") {
                SectionLabel("While playing")
                Card {
                    SwitchRow(Icons.Outlined.AllInclusive, "Autoplay next track", "Keep going with a related track", settings.autoplayNext) {
                        scope.launch { graph.prefs.setAutoplayNext(it) }
                    }
                    SwitchRow(Icons.Outlined.Repeat, "Loop track", "Repeat the current track by default", settings.loopVideo) {
                        scope.launch { graph.prefs.setLoopVideo(it) }
                    }
                    SwitchRow(Icons.Outlined.FormatQuote, "Synced lyrics", "Timed lyrics in the player and on the lock screen", settings.subtitleEnabled) {
                        scope.launch { graph.prefs.setSubtitleEnabled(it) }
                    }
                }
                SectionLabel("When you stop")
                Card {
                    SwitchRow(Icons.Outlined.SportsEsports, "Keep playing over games", "Don't pause when other apps make sound", settings.mixWithOthers) {
                        scope.launch { graph.prefs.setMixWithOthers(it) }
                    }
                    SwitchRow(Icons.Outlined.StopCircle, "Stop when swiped away", "End playback when you remove the app from recents", settings.stopOnSwipe) {
                        scope.launch { graph.prefs.setStopOnSwipe(it) }
                    }
                    SwitchRow(Icons.Outlined.History, "Forget finished tracks", "Remove the resume point once a track ends", settings.autoDeleteWatched) {
                        scope.launch { graph.prefs.setAutoDeleteWatched(it) }
                    }
                }
            }
        }

        if (page == SettingsPage.Downloads) {
            item(key = "page-Downloads") {
                SectionLabel("Quality")
                Card {
                    ChoiceRow(
                        title = "Download quality",
                        subtitle = "Maximum quality for offline files",
                        options = listOf("1080" to "1080p", "1440" to "1440p", "2160" to "2160p"),
                        selected = settings.downloadQuality,
                        onSelect = { scope.launch { graph.prefs.setDownloadQuality(it) } }
                    )
                    ChoiceRow(
                        title = "Parallel downloads",
                        subtitle = "Files downloading at the same time",
                        options = listOf("1" to "1", "2" to "2", "3" to "3", "4" to "4", "5" to "5"),
                        selected = settings.parallelDownloads.toString(),
                        onSelect = { scope.launch { graph.prefs.setParallelDownloads(it.toIntOrNull() ?: 2) } }
                    )
                }
                SectionLabel("Storage and network")
                Card {
                    SwitchRow(Icons.Outlined.Wifi, "Wi-Fi only", "Wait for an unmetered network", settings.wifiOnlyDownloads) {
                        scope.launch { graph.prefs.setWifiOnlyDownloads(it) }
                    }
                    ActionRow(
                        Icons.Outlined.FolderOpen, "Download folder",
                        if (settings.downloadFolder.isBlank()) "Private app storage, hidden from gallery" else Uri.decode(settings.downloadFolder)
                    ) { runCatching { folderPicker.launch(null) } }
                    if (settings.downloadFolder.isNotBlank()) {
                        ActionRow(Icons.Outlined.Restore, "Use default folder", "Go back to private app storage") {
                            scope.launch { graph.prefs.setDownloadFolder("") }
                        }
                    }
                }
            }
        }

        if (page == SettingsPage.Appearance) {
            item(key = "page-Appearance") {
                SectionLabel("Accent color")
                Card {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        listOf("white", "blue", "violet", "green", "orange", "pink").forEach { name ->
                            val c = accentFor(name)
                            val selected = settings.themeAccent.equals(name, ignoreCase = true)
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .border(2.dp, if (selected) c.primary else Color.Transparent, CircleShape)
                                    .padding(5.dp)
                                    .clip(CircleShape)
                                    .background(c.primary)
                                    .clickable(onClickLabel = name) { scope.launch { graph.prefs.setThemeAccent(name) } }
                                    .semantics { contentDescription = "$name accent" },
                                contentAlignment = Alignment.Center
                            ) {
                                if (selected) Icon(Icons.Rounded.Check, contentDescription = null, tint = c.onPrimary, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
                SectionLabel("Glass")
                Card {
                    SwitchRow(Icons.Outlined.WaterDrop, "Liquid Glass", "Refractive tab bar and player", settings.liquidGlass) {
                        scope.launch { graph.prefs.setLiquidGlass(it) }
                    }
                    SwitchRow(Icons.Outlined.Speed, "Performance mode", "Cheaper frost blur, no lens effect", settings.glassPerformance) {
                        scope.launch { graph.prefs.setGlassPerformance(it) }
                    }
                    SwitchRow(Icons.Outlined.BlurOff, "Reduce dynamic blur", "Solid surfaces instead of live blur", settings.reduceDynamicBlur) {
                        scope.launch { graph.prefs.setReduceDynamicBlur(it) }
                    }
                }
                SectionLabel("Display")
                Card {
                    SwitchRow(Icons.Outlined.DarkMode, "AMOLED black", "Pure black surfaces", settings.amoled) {
                        scope.launch { graph.prefs.setAmoled(it) }
                    }
                    SwitchRow(Icons.Outlined.Animation, "Reduced motion", "Shorter transitions and animations", settings.reducedMotion) {
                        scope.launch { graph.prefs.setReducedMotion(it) }
                    }
                    SwitchRow(Icons.Outlined.Image, "Home artwork", "Load cover images on the Home screen", settings.showThumbnails != "never") {
                        scope.launch { graph.prefs.setShowThumbnails(if (it) "always" else "never") }
                    }
                }
                SectionLabel("Home categories")
                Card {
                    val hidden = settings.hideCategories.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
                    Text(
                        "Tap to show or hide a category",
                        style = MaterialTheme.typography.bodySmall,
                        color = VPalette.TextSecondary,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppGraphCategories.categories.forEach { cat ->
                            val isHidden = cat.lowercase() in hidden
                            CategoryChip(label = cat, selected = !isHidden, onClick = {
                                val next = if (isHidden) hidden - cat.lowercase() else hidden + cat.lowercase()
                                scope.launch { graph.prefs.setHideCategories(next.joinToString(",")) }
                            })
                        }
                    }
                }
            }
        }

        if (page == SettingsPage.Updates) {
            item(key = "page-Updates") {
                SectionLabel("Status")
                Card {
                    InfoBlock {
                Text("Xylora ${BuildConfig.VERSION_NAME} (build ${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.titleSmall, color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                val u = updateState.available
                when {
                    updateState.checking -> Text("Checking for updates…", style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
                    updateState.downloading -> Text("Downloading v${u?.version}… ${updateState.progress}%", style = MaterialTheme.typography.bodySmall, color = accent.primary)
                    u != null -> {
                        Text("Update available: v${u.version}", style = MaterialTheme.typography.bodySmall, color = accent.primary, fontWeight = FontWeight.SemiBold)
                        if (u.changelog.isNotBlank()) {
                            Spacer(Modifier.height(4.dp))
                            Text(u.changelog, style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary, maxLines = 6, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (updateState.readyPath.isNotBlank()) {
                                OutlinedButton(
                                    onClick = {
                                        if (AppUpdater.canInstallPackages(context)) {
                                            AppUpdater.install(context, File(updateState.readyPath))
                                        } else {
                                            AppUpdater.openInstallPermissionSettings(context)
                                        }
                                    },
                                    shape = VShapes.Pill
                                ) { Text(if (AppUpdater.canInstallPackages(context)) "Install update" else "Allow installs", color = VPalette.TextPrimary) }
                            }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val m = AppUpdater.check(context)
                                        if (m != null) {
                                            AppUpdater.download(context, m)
                                        } else if (AppUpdater.state.value.error == null) {
                                            graph.messages.emit("Xylora is up to date")
                                        }
                                    }
                                },
                                shape = VShapes.Pill
                            ) { Text("Download update", color = VPalette.TextPrimary) }
                        }
                    }
                    else -> Text(
                        updateState.error ?: "You're on the latest version.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (updateState.error != null) accent.primary else VPalette.TextSecondary
                    )
                }
                if (updateState.error != null && u != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(updateState.error ?: "", style = MaterialTheme.typography.bodySmall, color = accent.primary)
                }
                if (!AppUpdater.canInstallPackages(context)) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Tap to allow “Install unknown apps” so updates can be installed.",
                        style = MaterialTheme.typography.labelMedium,
                        color = accent.primary,
                        modifier = Modifier.clip(VShapes.Pill).clickable { AppUpdater.openInstallPermissionSettings(context) }.padding(vertical = 4.dp)
                    )
                }
                    }
                }
                SectionLabel("Actions")
                Card {
                    SwitchRow(Icons.Outlined.Autorenew, "Automatic updates", "Check on launch and every 6 hours", settings.autoUpdate) {
                        scope.launch { graph.prefs.setAutoUpdate(it) }
                    }
                    ActionRow(Icons.Outlined.Refresh, "Check now", "Look for a new version") {
                        scope.launch {
                            AppUpdater.clearError()
                            val m = AppUpdater.check(context)
                            if (m != null) {
                                graph.messages.emit("Update v${m.version} found")
                            } else if (AppUpdater.state.value.error == null) {
                                graph.messages.emit("Xylora is up to date")
                            }
                        }
                    }
                    ActionRow(Icons.Outlined.InstallMobile, "Install downloaded", "Install a verified update that is waiting") {
                        scope.launch {
                            val done = withContext(Dispatchers.IO) { AppUpdater.installPending(context) }
                            if (!done) graph.messages.emit("No verified update is ready to install")
                        }
                    }
                }
                SectionLabel("Tools")
                Card {
                    ActionRow(Icons.Outlined.Build, "Check tools", "Look for newer extractor and client profiles") {
                        scope.launch {
                            val reached = runCatching { ToolsUpdater.check(context) }.getOrDefault(false)
                            graph.messages.emit(if (reached) "Tools checked" else "Could not check tools")
                        }
                    }
                    ActionRow(Icons.Outlined.Extension, "Use built-in extractor", "Drop the downloaded extractor") {
                        scope.launch {
                            graph.engine.reset()
                            graph.messages.emit("Using the built-in extractor")
                        }
                    }
                }
            }
        }

        if (page == SettingsPage.Sources) {
            item(key = "page-Sources") {
                SectionLabel("Status")
                Card {
                    InfoBlock {
                Text("Three-layer resolution", style = MaterialTheme.typography.titleSmall, color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "1. RemoteClients — InnerTubeX clients, PoTokens and media probes\n2. LocalExtractor — NewPipeExtractor inside the APK\n3. Piped — rotating public instances",
                    style = MaterialTheme.typography.bodySmall,
                    color = VPalette.TextSecondary
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    "Active layer: ${graph.resolver.activeSource.value}",
                    style = MaterialTheme.typography.labelMedium,
                    color = accent.primary
                )
                Spacer(Modifier.height(6.dp))
                Text(clientsInfo.ifBlank { "Loading clients.json…" }, style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
                    }
                }
                SectionLabel("Routing")
                Card {
                    SwitchRow(Icons.Outlined.AltRoute, "Force Piped only", "Skip the other two layers", settings.forcePipedOnly) {
                        scope.launch { graph.prefs.setForcePipedOnly(it) }
                    }
                    ActionRow(Icons.Outlined.Refresh, "Refresh clients.json", "Fetch the latest client profiles") {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { graph.clients.refresh() }
                            refreshClientsInfo()
                            graph.messages.emit(if (ok) "clients.json refreshed" else "Refresh failed — using cached clients")
                        }
                    }
                    ActionRow(Icons.Outlined.Dns, "Refresh servers", "Update the Piped instance list") {
                        scope.launch {
                            val ok = withContext(Dispatchers.IO) { graph.servers.refreshLive() }
                            graph.messages.emit(if (ok) "Piped instances refreshed" else "Instance refresh failed")
                        }
                    }
                }
                SectionLabel("Sign-in data")
                Card {
                    ActionRow(Icons.Outlined.Cookie, "Import cookies", "Paste a signed-in YouTube cookie header") {
                        authInput = ""
                        authDialog = "cookies"
                    }
                    ActionRow(Icons.Outlined.Key, "Set PO token", "Paste a Proof of Origin token") {
                        authInput = ""
                        authDialog = "potoken"
                    }
                    ActionRow(Icons.Outlined.Logout, "Clear auth", "Sign out and remove cookies and tokens") {
                        scope.launch {
                            graph.setSignedIn(false)
                            graph.clients.setPoToken("")
                            graph.messages.emit("Signed out • cookies, visitor data and PO tokens cleared")
                        }
                    }
                }
            }
        }

        if (page == SettingsPage.Rotation) {
            item(key = "page-Rotation") {
                SectionLabel("Status")
                Card {
                    InfoBlock {
                Text(
                    if (proxyStatus.enabled) "Active • ${proxyStatus.active}" else proxyStatus.reason,
                    style = MaterialTheme.typography.titleSmall,
                    color = if (proxyStatus.enabled) VPalette.Success else VPalette.TextPrimary,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "${proxyStatus.healthy}/${proxyStatus.total} healthy • ${proxyStatus.banned} cooling down • ${proxyStatus.bans} bans",
                    style = MaterialTheme.typography.bodySmall,
                    color = VPalette.TextSecondary
                )
                if (proxyStatus.lastBan.isNotBlank()) {
                    Text("Last ban: ${proxyStatus.lastBan}", style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
                }
                if (proxyStatus.lastFetch.isNotBlank()) {
                    Text("Last fetch: ${proxyStatus.lastFetch}", style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
                }
                Text(
                    "Rotates on every YouTube bot gate, 403/429, and stream ban. Hard-off while signed in.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VPalette.TextTertiary
                )
                    }
                }
                SectionLabel("Proxy pool")
                Card {
                    SwitchRow(Icons.Outlined.Autorenew, "Auto-fetch on ban", "Pull public proxies when the pool runs low", settings.autoFetchProxies) {
                        scope.launch {
                            graph.prefs.setAutoFetchProxies(it)
                            graph.rotator.autoFetchProxies = it
                        }
                    }
                    ActionRow(
                        Icons.Outlined.CloudDownload,
                        if (proxyStatus.busy) "Testing…" else "Fetch proxies", "Get and test public proxies"
                    ) {
                        scope.launch {
                            graph.rotator.autoFetchProxies = settings.autoFetchProxies
                            val res = graph.rotator.fetchPublicProxies()
                            graph.messages.emit(if (res.isNotBlank()) "Proxies: $res" else "Could not fetch proxies")
                        }
                    }
                    ActionRow(Icons.Outlined.AddLink, "Import proxies", "Add your own list") {
                        proxyInput = ""
                        proxyDialog = true
                    }
                    ActionRow(Icons.Outlined.SwapHoriz, "Rotate now", "Switch to the next proxy") {
                        val next = graph.rotator.rotateNow()
                        graph.messages.emit(if (next.isBlank()) "Rotation off" else "Rotated to $next")
                    }
                    ActionRow(Icons.Outlined.CleaningServices, "Drop banned", "Remove proxies that are cooling down") {
                        val removed = graph.rotator.pruneBanned()
                        graph.messages.emit("Removed $removed cooling-down proxies")
                    }
                    ActionRow(Icons.Outlined.DeleteSweep, "Clear pool", "Remove every proxy") {
                        graph.rotator.clearProxies()
                        graph.messages.emit("Proxy pool cleared")
                    }
                }
            }
        }

        if (page == SettingsPage.Data) {
            item(key = "page-Data") {
                SectionLabel("Backup")
                Card {
                    ActionRow(Icons.Outlined.Upload, "Back up all data", "Library, history and settings. Downloads and sign-in are not included") {
                        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
                        backupSaver.launch("xylora-backup-$day.json")
                    }
                    ActionRow(Icons.Outlined.Restore, "Restore backup", "Merge a backup file. Its settings replace yours") {
                        backupOpener.launch(arrayOf("*/*"))
                    }
                }
                SectionLabel("Cleanup")
                Card {
                    ActionRow(Icons.Outlined.History, "Clear listening history", "Remove resume positions and continue listening") {
                        scope.launch {
                            val ids = graph.db.watchProgressDao().allIds()
                            ids.forEach { graph.db.watchProgressDao().delete(it) }
                            graph.messages.emit("Listening history cleared")
                        }
                    }
                    ActionRow(Icons.Outlined.ManageSearch, "Clear search history", "Forget recent searches") {
                        scope.launch {
                            graph.db.searchHistoryDao().clear()
                            graph.messages.emit("Search history cleared")
                        }
                    }
                    ActionRow(Icons.Outlined.DeleteSweep, "Clear stream cache", "Free up to 500 MB of cached media") {
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                runCatching {
                                    val dir = File(context.cacheDir, "streams")
                                    dir.listFiles()?.forEach { it.deleteRecursively() }
                                }
                            }
                            graph.messages.emit("Stream cache cleared")
                        }
                    }
                }
                SectionLabel("Troubleshooting")
                Card {
                    ActionRow(Icons.Outlined.BugReport, "Error log", "See, copy and share what went wrong") {
                        onOpenErrorLog()
                    }
                    ActionRow(Icons.Outlined.InstallMobile, "Reset install prompt", "Show the install permission intro again") {
                        scope.launch {
                            graph.prefs.setInstallPromptShown(false)
                            graph.messages.emit("Install prompt will show on next launch")
                        }
                    }
                }
            }
        }

        if (page == SettingsPage.About) {
            item(key = "page-About") {
                Card {
                    InfoBlock {
                        Text("Xylora", style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "A native, ad-free YouTube music client. Signing in is optional.",
                            style = MaterialTheme.typography.bodySmall,
                            color = VPalette.TextSecondary
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            "Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                            style = MaterialTheme.typography.labelSmall,
                            color = VPalette.TextTertiary
                        )
                    }
                }
                SectionLabel("Maintainer")
                Card {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        IconBadge(Icons.Outlined.Person, Brush.linearGradient(listOf(Color(0xFF7B5CFF), Color(0xFFFF4D8D))))
                        Spacer(Modifier.width(12.dp))
                        RowText("mrk", "Looks after Xylora", Modifier.weight(1f))
                        Text(
                            "Maintainer",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White,
                            modifier = Modifier
                                .clip(VShapes.Pill)
                                .background(Brush.linearGradient(listOf(Color(0xFF7B5CFF), Color(0xFFFF4D8D))))
                                .padding(horizontal = 12.dp, vertical = 5.dp)
                        )
                    }
                }
                SectionLabel("License and source")
                Card {
                    ActionRow(Icons.Outlined.Gavel, "GNU GPL v3.0", "Free software, with no warranty") {
                        licenseFile = "LICENSE.txt"
                    }
                    ActionRow(Icons.Outlined.Description, "Open-source notices", "Code Xylora is built on") {
                        licenseFile = "NOTICE.txt"
                    }
                    ActionRow(Icons.Outlined.Code, "Source code", BuildConfig.REPO_SLUG) {
                        openLink("https://github.com/${BuildConfig.REPO_SLUG}")
                    }
                    ActionRow(Icons.Outlined.OpenInNew, "Releases", "Download the latest version") {
                        openLink(BuildConfig.RELEASES_URL)
                    }
                }
            }
        }
    }

    licenseFile?.let { name ->
        val paragraphs = remember(name) {
            runCatching { context.assets.open(name).bufferedReader().use { it.readText() } }
                .getOrDefault("Could not open the license file.")
                .split("\n\n")
        }
        AlertDialog(
            onDismissRequest = { licenseFile = null },
            containerColor = VPalette.SurfaceElevated,
            titleContentColor = VPalette.TextPrimary,
            textContentColor = VPalette.TextSecondary,
            title = { Text(if (name == "LICENSE.txt") "GNU GPL v3.0" else "Open-source notices") },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 420.dp)) {
                    items(paragraphs) { Text(it, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(bottom = 10.dp)) }
                }
            },
            confirmButton = {
                TextButton(onClick = { licenseFile = null }) { Text("Close", color = accent.primary) }
            }
        )
    }

    authDialog?.let { mode ->
        AlertDialog(
            onDismissRequest = { authDialog = null },
            containerColor = VPalette.SurfaceElevated,
            titleContentColor = VPalette.TextPrimary,
            textContentColor = VPalette.TextSecondary,
            title = { Text(if (mode == "cookies") "Import cookies" else "Set PO token") },
            text = {
                Column {
                    Text(
                        if (mode == "cookies") "Paste a Cookie header from a signed-in YouTube session (SID, HSID, SSID, SAPISID). Sent on every Innertube request."
                        else "Paste a YouTube Proof of Origin token. Unlocks clients marked requiresPotoken in clients.json.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = authInput,
                        onValueChange = { authInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = mode == "potoken",
                        maxLines = if (mode == "cookies") 4 else 1,
                        label = { Text(if (mode == "cookies") "name=value; name=value" else "po_token") }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val value = authInput.trim()
                    scope.launch {
                        if (mode == "cookies") {
                            graph.cookies.setCookieHeader(value)
                            if (graph.cookies.hasAuth()) {
                                graph.setSignedIn(true)
                                graph.messages.emit("Signed in • IP rotation off")
                            } else {
                                graph.messages.emit("Cookies imported")
                            }
                        } else {
                            graph.clients.setPoToken(value)
                            graph.messages.emit(if (value.isEmpty()) "PO token cleared" else "PO token saved")
                        }
                    }
                    authDialog = null
                }) { Text("Save", color = accent.primary) }
            },
            dismissButton = {
                TextButton(onClick = { authDialog = null }) { Text("Cancel", color = VPalette.TextSecondary) }
            }
        )
    }

    if (proxyDialog) {
        AlertDialog(
            onDismissRequest = { proxyDialog = false },
            containerColor = VPalette.SurfaceElevated,
            titleContentColor = VPalette.TextPrimary,
            textContentColor = VPalette.TextSecondary,
            title = { Text("Import proxy pool") },
            text = {
                Column {
                    Text(
                        "One proxy per line: http://host:port, http://user:pass@host:port, or socks5://host:port. " +
                            "Banned proxies are cooldowned and skipped automatically.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = proxyInput,
                        onValueChange = { proxyInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 8,
                        label = { Text("http://1.2.3.4:8080") }
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val added = graph.rotator.importProxies(proxyInput)
                    proxyDialog = false
                    scope.launch {
                        graph.rotator.autoFetchProxies = settings.autoFetchProxies
                        graph.messages.emit(if (added > 0) "$added proxies added" else "No valid proxies found")
                    }
                }) { Text("Add", color = accent.primary) }
            },
            dismissButton = {
                TextButton(onClick = { proxyDialog = false }) { Text("Cancel", color = VPalette.TextSecondary) }
            }
        )
    }
}

private enum class SettingsPage(
    val title: String,
    val summary: String,
    val icon: ImageVector
) {
    Playback("Playback", "Autoplay, looping and lyrics", Icons.Outlined.PlayArrow),
    Downloads("Downloads", "Quality, folder and Wi-Fi", Icons.Outlined.Download),
    Appearance("Appearance", "Colors, glass and Home", Icons.Outlined.Palette),
    Sources("Stream sources", "Where tracks load from", Icons.Outlined.Cloud),
    Rotation("IP rotation", "Ban-triggered proxy pool", Icons.Outlined.SwapHoriz),
    Updates("Updates", "App and tool updates", Icons.Outlined.SystemUpdate),
    Data("Data & storage", "Backup, history and cache", Icons.Outlined.Storage),
    About("About", "Maintainer and license", Icons.Outlined.Info)
}

/** Round back button above a large page title. */
@Composable
private fun SettingsHeader(title: String, onBack: () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Box(
            modifier = Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(VPalette.Surface)
                .border(1.dp, VPalette.Outline, CircleShape)
                .clickable(onClick = onBack),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.ChevronLeft, contentDescription = "Back", tint = VPalette.TextPrimary, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(20.dp))
        Text(title, style = MaterialTheme.typography.displayLarge, color = VPalette.TextPrimary, modifier = Modifier.padding(start = 4.dp))
    }
}

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .clip(VShapes.Small)
            .background(VPalette.SurfaceHigh)
            .padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(Icons.Outlined.Search, contentDescription = null, tint = VPalette.TextSecondary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(12.dp))
        Box(modifier = Modifier.weight(1f)) {
            if (value.isEmpty()) Text("Search settings", style = MaterialTheme.typography.bodyLarge, color = VPalette.TextSecondary)
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge.copy(color = VPalette.TextPrimary),
                cursorBrush = SolidColor(VPalette.TextPrimary),
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** Every control that search can find, with the page that holds it. */
private val searchIndex: List<Pair<String, SettingsPage>> by lazy {
    fun on(page: SettingsPage, vararg names: String) = names.map { it to page }
    on(SettingsPage.Playback, "Autoplay next track", "Loop track", "Synced lyrics", "Keep playing over games", "Stop when swiped away", "Forget finished tracks") +
        on(SettingsPage.Downloads, "Download quality", "Parallel downloads", "Wi-Fi only", "Download folder") +
        on(SettingsPage.Appearance, "Accent color", "Liquid Glass", "Performance mode", "Reduce dynamic blur", "AMOLED black", "Reduced motion", "Home artwork", "Home categories") +
        on(SettingsPage.Sources, "Force Piped only", "Refresh clients.json", "Refresh servers", "Import cookies", "Set PO token", "Clear auth") +
        on(SettingsPage.Rotation, "Auto-fetch on ban", "Fetch proxies", "Import proxies", "Rotate now", "Drop banned", "Clear pool") +
        on(SettingsPage.Updates, "Automatic updates", "Check now", "Install downloaded", "Check tools", "Use built-in extractor") +
        on(SettingsPage.Data, "Back up all data", "Restore backup", "Clear listening history", "Clear search history", "Clear stream cache", "Error log", "Reset install prompt") +
        on(SettingsPage.About, "Maintainer", "GNU GPL v3.0 license", "Open-source notices", "Source code", "Releases")
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = VPalette.TextSecondary,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 28.dp, bottom = 8.dp)
    )
}

@Composable
private fun Card(content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(VShapes.Medium)
            .background(VPalette.SurfaceHigh),
        content = content
    )
}

/**
 * Hairline above a row, starting where its text starts. It is drawn just outside the row,
 * so the card clips away the one above its first row.
 */
private fun Modifier.rowDivider(): Modifier = drawBehind {
    drawLine(VPalette.Outline, Offset(52.dp.toPx(), -0.5f), Offset(size.width, -0.5f), 1f)
}

@Composable
private fun IconBadge(icon: ImageVector, brush: Brush, size: Dp = 42.dp) {
    Box(
        modifier = Modifier.size(size).clip(RoundedCornerShape(size * 0.32f)).background(brush),
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(size * 0.55f))
    }
}

@Composable
private fun RowIcon(icon: ImageVector) {
    Icon(icon, contentDescription = null, tint = VPalette.TextPrimary, modifier = Modifier.size(22.dp))
    Spacer(Modifier.width(14.dp))
}

@Composable
private fun InfoBlock(content: @Composable ColumnScope.() -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), content = content)
}

@Composable
private fun RowText(title: String, subtitle: String, modifier: Modifier) {
    Column(modifier = modifier) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = VPalette.TextPrimary)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
    }
}

@Composable
private fun SwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().rowDivider().padding(horizontal = 16.dp, vertical = 11.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RowIcon(icon)
        RowText(title, subtitle, Modifier.weight(1f))
        Spacer(Modifier.width(10.dp))
        IosSwitch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun ActionRow(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().rowDivider().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RowIcon(icon)
        RowText(title, subtitle, Modifier.weight(1f))
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = VPalette.TextTertiary)
    }
}

/** A segmented control: all the options visible at once, no sideways scrolling. */
@Composable
private fun ChoiceRow(
    title: String,
    subtitle: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().rowDivider().padding(horizontal = 16.dp, vertical = 11.dp)) {
        RowText(title, subtitle, Modifier)
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth().clip(VShapes.Pill).background(Color(0xFF303033)).padding(4.dp)) {
            options.forEach { (value, label) ->
                val on = value == selected
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .clip(VShapes.Pill)
                        .background(if (on) Color(0xFF636366) else Color.Transparent)
                        .selectable(selected = on, role = Role.RadioButton) { if (!on) onSelect(value) }
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(label, style = MaterialTheme.typography.labelLarge, color = VPalette.TextPrimary)
                }
            }
        }
    }
}
