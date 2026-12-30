package com.xylora.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Group
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.BuildConfig
import com.xylora.app.data.network.WebSessionMode
import com.xylora.app.data.prefs.AppSettings
import com.xylora.app.di.AppGraph
import com.xylora.app.ui.components.ProfileAvatar
import com.xylora.app.ui.components.liquidGlassRim
import com.xylora.app.ui.components.ScreenHeader
import com.xylora.app.ui.theme.LocalXyloraAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import com.xylora.app.ui.theme.glass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun AccountScreen(
    graph: AppGraph,
    onOpenSettings: () -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenSubscriptions: () -> Unit,
    onOpenParty: () -> Unit,
    onOpenVideo: (String) -> Unit
) {
    val accent = LocalXyloraAccent.current
    val scope = rememberCoroutineScope()
    val settings by graph.prefs.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val subs by graph.db.subscriptionDao().observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val downloads by graph.db.downloadDao().observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val progress by graph.db.watchProgressDao().observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val playedCount = progress.size
    val completedDownloads = downloads.count { it.state == "DONE" }

    var editName by remember { mutableStateOf(false) }
    var nameInput by remember { mutableStateOf(settings.profileName) }

    val context = LocalContext.current
    val photoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            scope.launch {
                // The picker's access is temporary, so keep our own copy of the photo.
                val saved = withContext(Dispatchers.IO) {
                    runCatching {
                        val target = File(context.filesDir, "avatar_${System.currentTimeMillis()}")
                        context.contentResolver.openInputStream(uri)!!.use { input ->
                            target.outputStream().use { input.copyTo(it) }
                        }
                        context.filesDir.listFiles()
                            ?.filter { it.name.startsWith("avatar_") && it != target }
                            ?.forEach { it.delete() }
                        android.net.Uri.fromFile(target).toString()
                    }.getOrNull()
                }
                if (saved != null) graph.prefs.setProfileAvatar(saved)
                graph.messages.emit(if (saved != null) "Photo updated" else "Couldn't open that photo")
            }
        }
    }
    val pickPhoto: () -> Unit = {
        runCatching { photoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        Unit
    }
    val signInLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            graph.messages.emit("Signed in to YouTube Music • IP rotation off")
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(bottom = 36.dp)
    ) {
        item(key = "header") {
            androidx.compose.foundation.layout.Row(
                modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 10.dp, top = 12.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Profile", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold, color = VPalette.TextPrimary, modifier = Modifier.weight(1f))
                androidx.compose.material3.IconButton(onClick = onOpenSettings) {
                    Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = VPalette.TextPrimary)
                }
            }
        }

        item(key = "profile") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp)
                    .glass(VShapes.Large).liquidGlassRim(VShapes.Large)
                    .padding(horizontal = 16.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box {
                    Surface(
                        shape = CircleShape,
                        color = VPalette.SurfaceElevated,
                        border = BorderStroke(2.dp, accent.primary.copy(alpha = 0.7f)),
                        modifier = Modifier.size(92.dp).clip(CircleShape).clickable(onClick = pickPhoto)
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            ProfileAvatar(url = settings.profileAvatar, name = settings.profileName, size = 86.dp)
                        }
                    }
                    Surface(
                        shape = CircleShape,
                        color = accent.primary,
                        modifier = Modifier.align(Alignment.BottomEnd).size(28.dp).clickable(onClick = pickPhoto)
                    ) {
                        Icon(Icons.Rounded.Edit, contentDescription = "Choose photo", tint = accent.onPrimary, modifier = Modifier.padding(6.dp))
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = settings.profileName.ifBlank { "You" },
                        style = MaterialTheme.typography.headlineSmall,
                        color = VPalette.TextPrimary,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(6.dp))
                    Icon(
                        Icons.Rounded.Edit,
                        contentDescription = "Edit name",
                        tint = VPalette.TextTertiary,
                        modifier = Modifier.size(16.dp).clickable {
                            nameInput = settings.profileName
                            editName = true
                        }
                    )
                }
                Text(
                    "All data stays on this device",
                    style = MaterialTheme.typography.bodySmall,
                    color = VPalette.TextSecondary
                )
                Spacer(Modifier.height(12.dp))
                Surface(
                    shape = VShapes.Pill,
                    color = accent.soft,
                    border = BorderStroke(1.dp, accent.primary.copy(alpha = 0.4f))
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(accent.primary))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "Xylora ${BuildConfig.VERSION_NAME} • " +
                                if (settings.signedIn) "Signed in • rotation off" else "Anonymous • IP rotation active",
                            style = MaterialTheme.typography.labelMedium,
                            color = accent.primary,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                if (settings.signedIn) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                val cookie = runCatching { graph.cookies.header() }.getOrNull()
                                SignInActivity.start(context, WebSessionMode.SWITCH_CHANNEL, cookie)
                            },
                            modifier = Modifier.liquidGlassRim(VShapes.Pill),
                            shape = VShapes.Pill,
                            border = BorderStroke(1.dp, VPalette.EdgeLight),
                            colors = ButtonDefaults.outlinedButtonColors(containerColor = VPalette.SurfaceElevated.copy(alpha = 0.72f))
                        ) { Text("Switch account", color = VPalette.TextPrimary) }
                        Button(
                            onClick = {
                                scope.launch {
                                    SignInActivity.signOut(graph)
                                    graph.messages.emit("Signed out • IP rotation on")
                                }
                            },
                            modifier = Modifier.liquidGlassRim(VShapes.Pill),
                            shape = VShapes.Pill,
                            border = BorderStroke(1.dp, VPalette.EdgeLight),
                            colors = ButtonDefaults.buttonColors(containerColor = accent.primary.copy(alpha = 0.28f), contentColor = VPalette.TextPrimary)
                        ) { Text("Sign out") }
                    }
                } else {
                    Button(
                        onClick = {
                            signInLauncher.launch(
                                android.content.Intent(context, SignInActivity::class.java)
                            )
                        },
                        modifier = Modifier.liquidGlassRim(VShapes.Pill),
                        shape = VShapes.Pill,
                        border = BorderStroke(1.dp, VPalette.EdgeLight),
                        colors = ButtonDefaults.buttonColors(containerColor = accent.primary.copy(alpha = 0.28f), contentColor = VPalette.TextPrimary)
                    ) { Text("Sign in to YouTube Music", modifier = Modifier.padding(horizontal = 10.dp)) }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Signed-in streams stay ad-free and turn off IP rotation.",
                        style = MaterialTheme.typography.bodySmall,
                        color = VPalette.TextSecondary
                    )
                }
            }
        }

        if (settings.signedIn) item(key = "yt-account") { AccountLibrary(graph, onOpenVideo) }

        item(key = "stats") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                StatTile("Played", "$playedCount", Modifier.weight(1f))
                StatTile("Artists", "${subs.size}", Modifier.weight(1f))
                StatTile("Downloads", "$completedDownloads", Modifier.weight(1f))
            }
        }

        item(key = "replay") {
            ReplaySection(graph, onOpenVideo)
        }

        item(key = "menu") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .glass(VShapes.Large).liquidGlassRim(VShapes.Large)
            ) {
                MenuItem(Icons.Rounded.Settings, "Settings", "Playback, lyrics, look and downloads") { onOpenSettings() }
                MenuDivider()
                MenuItem(Icons.Rounded.Group, "Play together", "Listen in sync with friends") { onOpenParty() }
                MenuDivider()
                MenuItem(Icons.Rounded.VideoLibrary, "Library", "History, playlists, listen later") { onOpenLibrary() }
                MenuDivider()
                MenuItem(Icons.Rounded.Schedule, "Listen later", "Saved for another listen") { onOpenLibrary() }
                MenuDivider()
                MenuItem(Icons.Rounded.Subscriptions, "Subscribed artists", "${subs.size} channels") { onOpenSubscriptions() }
                MenuDivider()
                MenuItem(Icons.Rounded.PlaylistPlay, "Playlists", "Local playlists and saved mixes") { onOpenLibrary() }
            }
        }

        item(key = "data") {
            Text(
                "Local data",
                style = MaterialTheme.typography.titleLarge,
                color = VPalette.TextPrimary,
                modifier = Modifier.padding(start = 20.dp, end = 16.dp, top = 20.dp, bottom = 10.dp)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .glass(VShapes.Large).liquidGlassRim(VShapes.Large)
                    .padding(14.dp)
            ) {
                Text(
                    "Xylora does not create an account and never uploads your data. Your profile, listening progress, subscribed artists, playlists and downloads live only in this app's private storage.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VPalette.TextSecondary
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Clear listening history",
                        style = MaterialTheme.typography.labelMedium,
                        color = accent.primary,
                        modifier = Modifier.clip(VShapes.Pill).clickable {
                            scope.launch {
                                progress.forEach { graph.db.watchProgressDao().delete(it.videoId) }
                                graph.db.listenDao().clear()
                                graph.messages.emit("Listening history cleared")
                            }
                        }.padding(6.dp)
                    )
                    Text(
                        "Reset profile",
                        style = MaterialTheme.typography.labelMedium,
                        color = VPalette.TextSecondary,
                        modifier = Modifier.clip(VShapes.Pill).clickable {
                            scope.launch {
                                graph.prefs.setProfileName("You")
                                graph.prefs.setProfileAvatar("")
                                graph.messages.emit("Profile reset")
                            }
                        }.padding(6.dp)
                    )
                }
            }
        }

        item(key = "footer") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(20.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Info, contentDescription = null, tint = VPalette.TextTertiary, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    "Xylora • native Compose build • ${BuildConfig.REPO_SLUG.substringBefore('/')}/Xylora",
                    style = MaterialTheme.typography.labelSmall,
                    color = VPalette.TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    if (editName) {
        AlertDialog(
            onDismissRequest = { editName = false },
            containerColor = VPalette.SurfaceElevated,
            titleContentColor = VPalette.TextPrimary,
            title = { Text("Profile name") },
            text = {
                OutlinedTextField(
                    value = nameInput,
                    onValueChange = { nameInput = it.take(30) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch { graph.prefs.setProfileName(nameInput.trim().ifBlank { "You" }) }
                    editName = false
                }) { Text("Save", color = accent.primary) }
            },
            dismissButton = { TextButton(onClick = { editName = false }) { Text("Cancel", color = VPalette.TextSecondary) } }
        )
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier = Modifier) {
    val accent = LocalXyloraAccent.current
    Column(
        modifier = modifier.glass(VShapes.Large).liquidGlassRim(VShapes.Large).padding(vertical = 14.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(value, style = MaterialTheme.typography.headlineMedium, color = accent.primary, fontWeight = FontWeight.Bold)
        Text(label, style = MaterialTheme.typography.labelSmall, color = VPalette.TextSecondary, maxLines = 1)
    }
}

@Composable
private fun MenuItem(icon: ImageVector, title: String, subtitle: String, onClick: () -> Unit) {
    val accent = LocalXyloraAccent.current
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(accent.soft),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = accent.primary, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = VPalette.TextTertiary)
    }
}

@Composable
private fun MenuDivider() {
    Box(modifier = Modifier.fillMaxWidth().padding(start = 60.dp).height(1.dp).background(VPalette.OutlineSoft))
}
