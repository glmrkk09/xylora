package com.xylora.app.ui.screens

import androidx.compose.material.icons.rounded.Close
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.data.local.PlaylistEntity
import com.xylora.app.data.local.WatchLaterEntity
import com.xylora.app.data.local.WatchProgressEntity
import com.xylora.app.di.AppGraph
import com.xylora.app.domain.VideoItem
import com.xylora.app.domain.formatDuration
import com.xylora.app.ui.components.EmptyState
import com.xylora.app.ui.components.PlaylistCardRow
import com.xylora.app.ui.components.ScreenHeader
import com.xylora.app.ui.components.VideoRow
import com.xylora.app.ui.theme.LocalXyloraAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import com.xylora.app.ui.theme.glass
import kotlinx.coroutines.launch

@Composable
fun LibraryScreen(
    graph: AppGraph,
    onOpenVideo: (String) -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onOpenDownloads: () -> Unit,
    onOpenDeviceMusic: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenWatchHistory: () -> Unit,
    onOpenChannel: (String) -> Unit
) {
    val accent = LocalXyloraAccent.current
    val scope = rememberCoroutineScope()
    val continueWatching by graph.db.watchProgressDao().observeContinueWatching().collectAsStateWithLifecycle(initialValue = emptyList())
    val watchLater by graph.db.libraryDao().observeWatchLater().collectAsStateWithLifecycle(initialValue = emptyList())
    val playlists by graph.db.libraryDao().observePlaylists().collectAsStateWithLifecycle(initialValue = emptyList())
    val playlistVideoCount by graph.db.libraryDao().observePlaylistVideoCount().collectAsStateWithLifecycle(initialValue = 0)
    val downloads by graph.db.downloadDao().observeByState("DONE").collectAsStateWithLifecycle(initialValue = emptyList())
    val history by graph.db.searchHistoryDao().observeRecent().collectAsStateWithLifecycle(initialValue = emptyList())

    val listState = androidx.compose.foundation.lazy.rememberLazyListState()
    var showPlaylists by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

    if (showPlaylists) {
        var newName by remember { mutableStateOf("") }
        val downloaded = downloads.filter { it.playlistName.isNotBlank() }.groupBy { it.playlistName }.toSortedMap()
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showPlaylists = false },
            containerColor = VPalette.SurfaceElevated,
            title = { Text("Playlists", color = VPalette.TextPrimary) },
            text = {
                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.OutlinedTextField(
                            value = newName,
                            onValueChange = { newName = it },
                            placeholder = { Text("New playlist name") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        androidx.compose.material3.TextButton(
                            enabled = newName.isNotBlank(),
                            onClick = {
                                val name = newName.trim()
                                newName = ""
                                scope.launch {
                                    val now = System.currentTimeMillis()
                                    graph.db.libraryDao().upsertPlaylist(PlaylistEntity("local:$now", name, now))
                                }
                            }
                        ) { Text("Create", color = accent.primary) }
                    }
                    LazyColumn {
                        items(playlists, key = { "pl-${it.id}" }) { pl ->
                            LocalPlaylistRow(pl, onClick = { showPlaylists = false; onOpenPlaylist(pl.id) })
                        }
                        items(downloaded.keys.toList(), key = { "dlpl-$it" }) { name ->
                            Text(
                                "$name · ${downloaded[name]?.size ?: 0} downloaded",
                                color = VPalette.TextPrimary,
                                modifier = Modifier.fillMaxWidth().clickable { showPlaylists = false; onOpenDownloads() }.padding(vertical = 12.dp)
                            )
                        }
                    }
                }
            },
            confirmButton = {
                androidx.compose.material3.TextButton(onClick = { showPlaylists = false }) { Text("Close", color = accent.primary) }
            }
        )
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        item(key = "header") {
            ScreenHeader(
                title = "Library",
                subtitle = "${continueWatching.size} in progress · ${playlists.size} playlists · ${playlistVideoCount + watchLater.size} saved"
            )
        }

        item(key = "quick") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QuickTile(
                    icon = Icons.Rounded.Download,
                    title = "Downloads",
                    subtitle = "${downloads.size} saved",
                    modifier = Modifier.weight(1f),
                    onClick = onOpenDownloads
                )
                QuickTile(
                    icon = Icons.Rounded.Schedule,
                    title = "Listen later",
                    subtitle = "${watchLater.size} tracks",
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenPlaylist("@watchlater") }
                )
            }
        }

        item(key = "device-music") {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)) {
                QuickTile(
                    icon = Icons.Rounded.LibraryMusic,
                    title = "On this phone",
                    subtitle = "Your music files",
                    modifier = Modifier.weight(1f),
                    onClick = onOpenDeviceMusic
                )
            }
        }

        item(key = "watch-history") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                QuickTile(
                    icon = Icons.Rounded.History,
                    title = "History",
                    subtitle = "Played tracks",
                    modifier = Modifier.weight(1f),
                    onClick = onOpenWatchHistory
                )
                QuickTile(
                    icon = Icons.Rounded.VideoLibrary,
                    title = "Playlists",
                    subtitle = "${playlists.size} playlists",
                    modifier = Modifier.weight(1f),
                    onClick = { showPlaylists = true }
                )
            }
        }

        item(key = "history-chip") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = VShapes.Pill,
                    color = VPalette.SurfaceElevated,
                    border = androidx.compose.foundation.BorderStroke(1.dp, VPalette.Outline),
                    modifier = Modifier.clip(VShapes.Pill).clickable(onClick = onOpenHistory)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Icon(Icons.Rounded.History, contentDescription = null, tint = VPalette.TextSecondary, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Search history (${history.size})", style = MaterialTheme.typography.labelMedium, color = VPalette.TextSecondary)
                    }
                }
                Spacer(Modifier.weight(1f))
                if (history.isNotEmpty()) {
                    Text(
                        "Clear",
                        style = MaterialTheme.typography.labelMedium,
                        color = accent.primary,
                        modifier = Modifier.clip(VShapes.Pill).clickable {
                            scope.launch { graph.db.searchHistoryDao().clear() }
                        }.padding(8.dp)
                    )
                }
            }
        }

        // Continue listening
        item(key = "continue-header") {
            SectionTitle("Continue listening", continueWatching.size, accent.primary)
        }
        if (continueWatching.isEmpty()) {
            item(key = "continue-empty") {
                Text(
                    "Tracks you start playing appear here with your progress.",
                    style = MaterialTheme.typography.bodySmall,
                    color = VPalette.TextTertiary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
        } else {
            items(continueWatching, key = { "cw-${it.videoId}" }) { row ->
                ContinueRow(row, onClick = { onOpenVideo(row.videoId) }, onRemove = {
                    scope.launch { graph.db.watchProgressDao().delete(row.videoId) }
                })
            }
        }

        // Listen later preview
        if (watchLater.isNotEmpty()) {
            item(key = "wl-header") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionTitleText("Listen later", accent.primary, Modifier.weight(1f))
                    Text(
                        "See all",
                        style = MaterialTheme.typography.labelMedium,
                        color = accent.primary,
                        modifier = Modifier.clip(VShapes.Pill).clickable { onOpenPlaylist("@watchlater") }.padding(6.dp)
                    )
                }
            }
            items(watchLater.take(4), key = { "wl-${it.videoId}" }) { row ->
                val item = VideoItem(
                    id = row.videoId,
                    title = row.title,
                    channelName = row.channelName,
                    thumbnailUrl = row.thumbnailUrl,
                    durationSec = row.durationSec
                )
                VideoRow(item = item, onClick = { onOpenVideo(item.id) }, trailing = {
                        androidx.compose.material3.IconButton(onClick = { scope.launch { graph.db.libraryDao().deleteWatchLater(item.id) } }) {
                            Icon(androidx.compose.material.icons.Icons.Rounded.Close, contentDescription = "Remove from Listen later", tint = VPalette.TextSecondary)
                        }
                    })
            }
        }

        // Downloads preview
        if (downloads.isNotEmpty()) {
            item(key = "dl-header") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    SectionTitleText("Downloaded", accent.primary, Modifier.weight(1f))
                    Text(
                        "See all",
                        style = MaterialTheme.typography.labelMedium,
                        color = accent.primary,
                        modifier = Modifier.clip(VShapes.Pill).clickable(onClick = onOpenDownloads).padding(6.dp)
                    )
                }
            }
            items(downloads.take(3), key = { "dl-${it.id}" }) { row ->
                val item = VideoItem(
                    id = row.videoId,
                    title = row.title,
                    channelName = row.channelName,
                    thumbnailUrl = row.thumbnailUrl,
                    durationSec = row.durationSec
                )
                VideoRow(item = item, onClick = { onOpenVideo(item.id) })
            }
        }

        if (continueWatching.isEmpty() && playlists.isEmpty() && watchLater.isEmpty() && downloads.isEmpty()) {
            item(key = "fully-empty") {
                EmptyState(
                    icon = Icons.Rounded.VideoLibrary,
                    title = "Your library is empty",
                    message = "Play something, save tracks to a playlist, or download them for offline listening.",
                    actionLabel = "Search music",
                    onAction = onOpenHistory
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(title: String, count: Int, accent: androidx.compose.ui.graphics.Color) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(title, style = MaterialTheme.typography.titleLarge, color = VPalette.TextPrimary, fontWeight = FontWeight.Bold)
        Spacer(Modifier.width(8.dp))
        if (count > 0) {
            Surface(shape = VShapes.Pill, color = accent.copy(alpha = 0.16f)) {
                Text(
                    "$count",
                    style = MaterialTheme.typography.labelSmall,
                    color = accent,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                )
            }
        }
    }
}

@Composable
private fun SectionTitleText(title: String, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    Text(title, style = MaterialTheme.typography.titleLarge, color = VPalette.TextPrimary, fontWeight = FontWeight.Bold, modifier = modifier)
}

@Composable
private fun QuickTile(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val accent = LocalXyloraAccent.current
    Box(
        modifier = modifier.glass(VShapes.Large).clickable(onClick = onClick)
    ) {
        Row(modifier = Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(accent.soft),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon, contentDescription = null, tint = accent.primary, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(10.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleSmall, color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = VPalette.TextSecondary, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ContinueRow(row: WatchProgressEntity, onClick: () -> Unit, onRemove: () -> Unit) {
    val accent = LocalXyloraAccent.current
    val item = VideoItem(
        id = row.videoId,
        title = row.title.ifBlank { "Video ${row.videoId}" },
        channelName = row.channelName,
        thumbnailUrl = row.thumbnailUrl
    )
    val frac = if (row.durationMs > 0) (row.positionMs.toFloat() / row.durationMs).coerceIn(0f, 1f) else 0f
    Box {
        VideoRow(
            item = item,
            onClick = onClick,
            showDuration = false,
            trailing = {
                Column {
                    Text(
                        text = buildString {
                            append("Resume at ${formatDuration((row.positionMs / 1000).toInt())}")
                            if (row.durationMs > 0) append(" • ${formatDuration((row.durationMs / 1000).toInt())}")
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = accent.primary,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(VShapes.Pill)
                            .background(VPalette.SurfaceHigh)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(frac)
                                .height(3.dp)
                                .clip(VShapes.Pill)
                                .background(accent.primary)
                        )
                    }
                }
            }
        )
    }
}

@Composable
private fun LocalPlaylistRow(playlist: PlaylistEntity, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)).background(VPalette.SurfaceHigh),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.PlaylistPlay, contentDescription = null, tint = LocalXyloraAccent.current.primary, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(playlist.title, style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text("Local playlist", style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
        }
    }
}
