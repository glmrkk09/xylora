package com.xylora.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.BuildConfig
import com.xylora.app.data.prefs.AppSettings
import com.xylora.app.di.AppGraph
import com.xylora.app.ui.components.CategoryChip
import com.xylora.app.ui.components.IosSwitch
import com.xylora.app.ui.components.ScreenHeader
import com.xylora.app.ui.theme.LocalVitreoAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import com.xylora.app.ui.theme.glass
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
    onOpenErrorLog: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accent = LocalVitreoAccent.current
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

    var clientsInfo by remember { mutableStateOf("") }
    var authDialog by remember { mutableStateOf<String?>(null) }
    var authInput by remember { mutableStateOf("") }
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

    val openSection = androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    androidx.activity.compose.BackHandler(enabled = openSection.value != null) { openSection.value = null }

    androidx.compose.runtime.CompositionLocalProvider(LocalOpenSection provides openSection) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(bottom = 40.dp)
    ) {
        item(key = "header") {
            ScreenHeader(
                title = openSection.value ?: "Settings",
                subtitle = openSection.value?.let { sectionOf(it).summary } ?: "Make Xylora yours",
                onBack = { if (openSection.value != null) openSection.value = null else onBack() }
            )
        }

        // ---------------- Playback ----------------
        item(key = "playback") {
            SettingsGroup("Playback") {
            ChoiceRow(
                title = "Preferred quality",
                subtitle = "Used for streaming and as the default download ceiling",
                options = listOf("auto" to "Auto", "2160" to "2160p", "1440" to "1440p", "1080" to "1080p", "720" to "720p", "480" to "480p", "360" to "360p"),
                selected = settings.preferredQuality,
                onSelect = { scope.launch { graph.prefs.setPreferredQuality(it) } }
            )
            ChoiceRow(
                title = "Default playback speed",
                subtitle = "Applied to every track when it opens",
                options = listOf("0.5" to "0.5x", "0.75" to "0.75x", "1.0" to "1x", "1.25" to "1.25x", "1.5" to "1.5x", "2.0" to "2x"),
                selected = settings.defaultPlaybackSpeed.toString(),
                onSelect = { scope.launch { graph.prefs.setPlaybackSpeed(it.toFloat()) } }
            )
            SwitchRow("Stop when swiped away", "End playback when you remove the app from recents", settings.stopOnSwipe) {
                scope.launch { graph.prefs.setStopOnSwipe(it) }
            }
            SwitchRow("Autoplay next track", "Keep the music going with the next related track", settings.autoplayNext) {
                scope.launch { graph.prefs.setAutoplayNext(it) }
            }
            SwitchRow("Autoplay on home", "Mute previews while browsing the home feed", settings.autoplay) {
                scope.launch { graph.prefs.setAutoplayHome(it) }
            }
            SwitchRow("Loop track", "Repeat the current track by default", settings.loopVideo) {
                scope.launch { graph.prefs.setLoopVideo(it) }
            }
            SwitchRow("Data saver", "Prefer lower resolutions on mobile data", settings.dataSaver) {
                scope.launch { graph.prefs.setDataSaver(it) }
            }
            ChoiceRow(
                title = "Skip intro length",
                subtitle = "Quick seek hint for tracks with long intros",
                options = listOf("0" to "Off", "5" to "5s", "10" to "10s", "15" to "15s"),
                selected = settings.skipIntroSec.toString(),
                onSelect = { scope.launch { graph.prefs.setSkipIntro(it.toIntOrNull() ?: 0) } }
            )
            }
        }

        // ---------------- Liquid Glass ----------------
        item(key = "glass") {
            SettingsGroup("Liquid Glass") {
            SwitchRow("Liquid Glass", "Frosted, refractive surfaces for the tab bar and player", settings.liquidGlass) {
                scope.launch { graph.prefs.setLiquidGlass(it) }
            }
            SwitchRow("Performance mode", "Cheaper frost blur, no lens refraction", settings.glassPerformance) {
                scope.launch { graph.prefs.setGlassPerformance(it) }
            }
            SwitchRow("Reduce dynamic blur", "Solid surfaces instead of live backdrop sampling", settings.reduceDynamicBlur) {
                scope.launch { graph.prefs.setReduceDynamicBlur(it) }
            }
            }
        }

        // ---------------- Lyrics ----------------
        item(key = "lyrics") {
            SettingsGroup("Lyrics") {
            SwitchRow("Synced lyrics", "Show timed lyrics and the current line on the lock screen", settings.subtitleEnabled) {
                scope.launch { graph.prefs.setSubtitleEnabled(it) }
            }
            Text(
                "Lyrics come from the same providers as ReChord, including BetterLyrics, LyricsPlus, LRCLIB, SimpMusic and YouTube Music, with word-by-word timing where available.",
                style = MaterialTheme.typography.bodySmall,
                color = VPalette.TextSecondary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
            }
        }

        // ---------------- Downloads ----------------
        item(key = "downloads") {
            SettingsGroup("Downloads") {
            ChoiceRow(
                title = "Download quality",
                subtitle = "Maximum quality for offline files",
                options = listOf("1080" to "1080p", "1440" to "1440p", "2160" to "2160p"),
                selected = settings.downloadQuality,
                onSelect = { scope.launch { graph.prefs.setDownloadQuality(it) } }
            )
            ChoiceRow(
                title = "Parallel downloads",
                subtitle = "How many files may download at the same time",
                options = listOf("1" to "1", "2" to "2", "3" to "3", "4" to "4", "5" to "5"),
                selected = settings.parallelDownloads.toString(),
                onSelect = { scope.launch { graph.prefs.setParallelDownloads(it.toIntOrNull() ?: 2) } }
            )
            SwitchRow("Wi-Fi only", "Wait for unmetered networks before downloading", settings.wifiOnlyDownloads) {
                scope.launch { graph.prefs.setWifiOnlyDownloads(it) }
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("Download folder", style = MaterialTheme.typography.titleSmall, color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = if (settings.downloadFolder.isBlank()) "Default: private app storage, hidden from gallery" else settings.downloadFolder,
                        style = MaterialTheme.typography.bodySmall,
                        color = VPalette.TextSecondary,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { runCatching { folderPicker.launch(null) } }, shape = VShapes.Pill) {
                    Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp), tint = VPalette.TextPrimary)
                    Spacer(Modifier.width(4.dp))
                    Text("Change", color = VPalette.TextPrimary, style = MaterialTheme.typography.labelMedium)
                }
                if (settings.downloadFolder.isNotBlank()) {
                    Spacer(Modifier.width(6.dp))
                    Text(
                        "Reset",
                        style = MaterialTheme.typography.labelMedium,
                        color = accent.primary,
                        modifier = Modifier.clip(VShapes.Pill).clickable { scope.launch { graph.prefs.setDownloadFolder("") } }.padding(6.dp)
                    )
                }
            }
            SwitchRow("Delete played tracks", "Remove a download from the list once it finishes playing", settings.autoDeleteWatched) {
                scope.launch { graph.prefs.setAutoDeleteWatched(it) }
            }
            }
        }

        // ---------------- Appearance ----------------
        item(key = "appearance") {
            SettingsGroup("Appearance") {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("white", "blue", "violet", "green", "orange", "pink").forEach { name ->
                    val c = accentFor(name)
                    val selected = settings.themeAccent.equals(name, ignoreCase = true)
                    Surface(
                        modifier = Modifier.clip(VShapes.Pill).clickable {
                            scope.launch { graph.prefs.setThemeAccent(name) }
                        },
                        shape = VShapes.Pill,
                        color = VPalette.SurfaceElevated,
                        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) c.primary else VPalette.Outline)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)) {
                            Box(modifier = Modifier.size(16.dp).clip(CircleShape).background(c.primary))
                            Spacer(Modifier.width(6.dp))
                            Text(name.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelMedium, color = VPalette.TextPrimary)
                            if (selected) {
                                Spacer(Modifier.width(4.dp))
                                Icon(Icons.Rounded.Check, contentDescription = null, tint = c.primary, modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }
            SwitchRow("AMOLED black", "Use pure black backgrounds to save battery", settings.amoled) {
                scope.launch { graph.prefs.setAmoled(it) }
            }
            SwitchRow("Reduced motion", "Shorten transitions and press animations", settings.reducedMotion) {
                scope.launch { graph.prefs.setReducedMotion(it) }
            }
            ChoiceRow(
                title = "Text size",
                subtitle = "Adjusts metadata and description scaling",
                options = listOf("0" to "Compact", "1" to "Default", "2" to "Large"),
                selected = settings.fontSize.toString(),
                onSelect = { scope.launch { graph.prefs.setFontSize(it.toIntOrNull() ?: 1) } }
            )
            ChoiceRow(
                title = "Show thumbnails",
                subtitle = "Control image loading in feeds",
                options = listOf("always" to "Always", "wifi" to "Wi-Fi only", "never" to "Never"),
                selected = settings.showThumbnails,
                onSelect = { scope.launch { graph.prefs.setShowThumbnails(it) } }
            )
            }
        }

        // ---------------- Feed ----------------
        item(key = "feed") {
            SettingsGroup("Home feed") {
            SwitchRow("Hide played tracks", "Dim or skip tracks found in your listening history", settings.hideWatched) {
                scope.launch { graph.prefs.setHideWatched(it) }
            }
            SwitchRow("Autoplay in feed", "Muted inline previews while scrolling", settings.autoplayInFeed) {
                scope.launch { graph.prefs.setAutoplayInFeed(it) }
            }
            val allCategories = AppGraphCategories.categories
            val hidden = remember(settings.hideCategories) {
                settings.hideCategories.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
            }
            Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text("Categories to hide", style = MaterialTheme.typography.titleSmall, color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                Text("Hidden categories disappear from the home chip row", style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    allCategories.forEach { cat ->
                        val isHidden = cat.lowercase() in hidden
                        CategoryChip(label = cat, selected = !isHidden, onClick = {
                            val next = if (isHidden) hidden + cat.lowercase() else hidden - cat.lowercase()
                            scope.launch { graph.prefs.setHideCategories(next.joinToString(",")) }
                        })
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    "Selected categories stay visible. Tap to toggle.",
                    style = MaterialTheme.typography.labelSmall,
                    color = VPalette.TextTertiary
                )
            }
            ActionRow(
                title = "Reset category order",
                subtitle = "Restore the default chip ordering",
                onClick = {
                    scope.launch {
                        graph.prefs.setCategoryOrder("")
                        graph.messages.emit("Category order reset")
                    }
                }
            )
            }
        }

        // ---------------- Updates ----------------
        item(key = "updates") {
            SettingsGroup("Updates") {
            SwitchRow("Automatic updates", "Check GitHub releases on launch and every 6 hours", settings.autoUpdate) {
                scope.launch { graph.prefs.setAutoUpdate(it) }
            }
            InfoCard {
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
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    onClick = {
                        scope.launch {
                            val reached = runCatching { ToolsUpdater.check(context) }.getOrDefault(false)
                            graph.messages.emit(if (reached) "Tools checked" else "Could not check tools")
                        }
                    },
                    shape = VShapes.Pill
                ) { Text("Check tools", color = VPalette.TextPrimary) }
                Text(
                    "Use built-in extractor",
                    style = MaterialTheme.typography.labelMedium,
                    color = accent.primary,
                    modifier = Modifier.clip(VShapes.Pill).clickable {
                        scope.launch {
                            graph.engine.reset()
                            graph.messages.emit("Using the built-in extractor")
                        }
                    }.padding(vertical = 8.dp)
                )
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                AppUpdater.clearError()
                                val m = AppUpdater.check(context)
                                if (m != null) {
                                    graph.messages.emit("Update v${m.version} found")
                                } else if (AppUpdater.state.value.error == null) {
                                    graph.messages.emit("Xylora is up to date")
                                }
                            }
                        },
                        shape = VShapes.Pill
                    ) { Text("Check now", color = VPalette.TextPrimary) }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val done = withContext(Dispatchers.IO) { AppUpdater.installPending(context) }
                                if (!done) graph.messages.emit("No verified update is ready to install")
                            }
                        },
                        shape = VShapes.Pill
                    ) { Text("Install downloaded", color = VPalette.TextPrimary) }
                }
            }
            }
        }

        // ---------------- Stream sources ----------------
        item(key = "sources") {
            SettingsGroup("Stream sources") {
            InfoCard {
                Text("Three-layer resolution", style = MaterialTheme.typography.titleSmall, color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "1. RemoteClients — ReChord/InnerTubeX clients, PoTokens and media probes\n2. LocalExtractor — NewPipeExtractor inside the APK\n3. Piped — rotating public instances",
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
                Spacer(Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) { graph.clients.refresh() }
                                refreshClientsInfo()
                                graph.messages.emit(if (ok) "clients.json refreshed" else "Refresh failed — using cached clients")
                            }
                        },
                        shape = VShapes.Pill
                    ) { Text("Refresh clients.json", color = VPalette.TextPrimary) }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                val ok = withContext(Dispatchers.IO) { graph.servers.refreshLive() }
                                graph.messages.emit(if (ok) "Piped instances refreshed" else "Instance refresh failed")
                            }
                        },
                        shape = VShapes.Pill
                    ) { Text("Refresh servers", color = VPalette.TextPrimary) }
                    OutlinedButton(
                        onClick = { authInput = ""; authDialog = "cookies" },
                        shape = VShapes.Pill
                    ) { Text("Import cookies", color = VPalette.TextPrimary) }
                    OutlinedButton(
                        onClick = { authInput = ""; authDialog = "potoken" },
                        shape = VShapes.Pill
                    ) { Text("Set PO token", color = VPalette.TextPrimary) }
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                graph.setSignedIn(false)
                                graph.clients.setPoToken("")
                                graph.messages.emit("Signed out • cookies, visitor data and PO tokens cleared")
                            }
                        },
                        shape = VShapes.Pill
                    ) { Text("Clear auth", color = VPalette.TextPrimary) }
                }
            }
            SwitchRow("Force Piped only", "Skip LocalExtractor and RemoteClients when resolving", settings.forcePipedOnly) {
                scope.launch { graph.prefs.setForcePipedOnly(it) }
            }
            }
        }

        // ---------------- IP rotation ----------------
        item(key = "rotation") {
            SettingsGroup("IP rotation") {
            InfoCard {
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
                Spacer(Modifier.height(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.horizontalScroll(rememberScrollState())
                ) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                graph.rotator.autoFetchProxies = settings.autoFetchProxies
                                val res = graph.rotator.fetchPublicProxies()
                                graph.messages.emit(if (res.isNotBlank()) "Proxies: $res" else "Could not fetch proxies")
                            }
                        },
                        shape = VShapes.Pill
                    ) { Text(if (proxyStatus.busy) "Testing…" else "Fetch proxies", color = VPalette.TextPrimary) }
                    OutlinedButton(
                        onClick = { proxyInput = ""; proxyDialog = true },
                        shape = VShapes.Pill
                    ) { Text("Import proxies", color = VPalette.TextPrimary) }
                    OutlinedButton(
                        onClick = {
                            val next = graph.rotator.rotateNow()
                            graph.messages.emit(if (next.isBlank()) "Rotation off" else "Rotated to $next")
                        },
                        shape = VShapes.Pill
                    ) { Text("Rotate now", color = VPalette.TextPrimary) }
                    OutlinedButton(
                        onClick = {
                            val removed = graph.rotator.pruneBanned()
                            graph.messages.emit("Removed $removed cooling-down proxies")
                        },
                        shape = VShapes.Pill
                    ) { Text("Drop banned", color = VPalette.TextPrimary) }
                    OutlinedButton(
                        onClick = {
                            graph.rotator.clearProxies()
                            graph.messages.emit("Proxy pool cleared")
                        },
                        shape = VShapes.Pill
                    ) { Text("Clear pool", color = VPalette.TextPrimary) }
                }
            }
            SwitchRow("Auto-fetch on ban", "Pull fresh public proxies when the pool runs low", settings.autoFetchProxies) {
                scope.launch {
                    graph.prefs.setAutoFetchProxies(it)
                    graph.rotator.autoFetchProxies = it
                }
            }
            }
        }

        // ---------------- Data & about ----------------
        item(key = "data") {
            SettingsGroup("Data & storage") {
            ActionRow(
                title = "Error log",
                subtitle = "See, copy and share everything that went wrong",
                onClick = onOpenErrorLog
            )
            ActionRow(
                title = "Clear listening history",
                subtitle = "Remove all resume positions and continue listening entries",
                onClick = {
                    scope.launch {
                        val ids = graph.db.watchProgressDao().allIds()
                        ids.forEach { graph.db.watchProgressDao().delete(it) }
                        graph.messages.emit("Listening history cleared")
                    }
                }
            )
            ActionRow(
                title = "Clear search history",
                subtitle = "Forget recent searches",
                onClick = {
                    scope.launch {
                        graph.db.searchHistoryDao().clear()
                        graph.messages.emit("Search history cleared")
                    }
                }
            )
            ActionRow(
                title = "Clear stream cache",
                subtitle = "Free up to 500 MB of cached media segments",
                onClick = {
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
            )
            ActionRow(
                title = "Reset install prompt",
                subtitle = "Show the “Install unknown apps” onboarding again",
                onClick = {
                    scope.launch {
                        graph.prefs.setInstallPromptShown(false)
                        graph.messages.emit("Install prompt will show on next launch")
                    }
                }
            )
            }
        }

        item(key = "about") {
            SettingsGroup("About") {
            InfoCard {
                Text("Xylora", style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(4.dp))
                Text(
                    "A native, ad-free YouTube client. Everything runs inside the APK: no accounts, no telemetry, no external binaries.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VPalette.TextSecondary
                )
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clip(VShapes.Pill).clickable {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.RELEASES_URL)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }.padding(vertical = 4.dp)) {
                    Text(BuildConfig.RELEASES_URL, style = MaterialTheme.typography.labelMedium, color = accent.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(4.dp))
                    Icon(Icons.Rounded.OpenInNew, contentDescription = null, tint = accent.primary, modifier = Modifier.size(14.dp))
                }
                Spacer(Modifier.height(4.dp))
                Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.labelSmall, color = VPalette.TextTertiary)
            }
            }
        }
    }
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

/** Which section is open; null shows the list of sections. */
private val LocalOpenSection = androidx.compose.runtime.compositionLocalOf<androidx.compose.runtime.MutableState<String?>> {
    error("No settings section state")
}

private class Section(val summary: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val color: Color)

private fun sectionOf(title: String): Section = when (title) {
    "Playback" -> Section("Quality, speed and autoplay", Icons.Rounded.PlayArrow, Color(0xFFFF3B30))
    "Liquid Glass" -> Section("Blur and performance", Icons.Rounded.WaterDrop, Color(0xFF32ADE6))
    "Lyrics" -> Section("Synced lines on player and lock screen", Icons.Rounded.FormatQuote, Color(0xFFAF52DE))
    "Downloads" -> Section("Quality, folder and Wi-Fi", Icons.Rounded.Download, Color(0xFF34C759))
    "Appearance" -> Section("Color, text and artwork", Icons.Rounded.Palette, Color(0xFFFF9500))
    "Home feed" -> Section("Categories and played tracks", Icons.Rounded.Home, Color(0xFF007AFF))
    "Updates" -> Section("App and tool updates", Icons.Rounded.SystemUpdate, Color(0xFF5856D6))
    "Stream sources" -> Section("Where tracks load from", Icons.Rounded.Cloud, Color(0xFF00C7BE))
    "IP rotation" -> Section("Ban-triggered proxy pool", Icons.Rounded.SwapHoriz, Color(0xFFA2845E))
    "About" -> Section("Version and details", Icons.Rounded.Info, Color(0xFF8E8E93))
    else -> Section("History, cache and error log", Icons.Rounded.Storage, Color(0xFF8E8E93))
}

@Composable
private fun SettingsGroup(title: String, content: @Composable () -> Unit) {
    var open by LocalOpenSection.current
    val section = sectionOf(title)
    when (open) {
        null -> Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .glass(VShapes.Large)
                .clickable { open = title }
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(36.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(10.dp)).background(section.color),
                contentAlignment = Alignment.Center
            ) {
                Icon(section.icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                Text(section.summary, style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
            }
            Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = VPalette.TextTertiary)
        }
        title -> Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .glass(VShapes.Large)
                .padding(vertical = 8.dp)
        ) { content() }
    }
}

@Composable
private fun InfoCard(content: @Composable () -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) { content() }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    val accent = LocalVitreoAccent.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
        }
        Spacer(Modifier.width(10.dp))
        IosSwitch(
            checked = checked,
            onCheckedChange = onChange,
        )
    }
}

@Composable
private fun ChoiceRow(
    title: String,
    subtitle: String,
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
        Spacer(Modifier.height(8.dp))
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            options.forEach { (value, label) ->
                CategoryChip(label = label, selected = value == selected, onClick = { if (value != selected) onSelect(value) })
            }
        }
    }
}

@Composable
private fun ActionRow(title: String, subtitle: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = VPalette.TextTertiary)
    }
}
