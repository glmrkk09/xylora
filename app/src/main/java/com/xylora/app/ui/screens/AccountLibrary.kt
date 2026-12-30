package com.xylora.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import coil.compose.AsyncImage
import com.xylora.app.playback.PlayQueue
import com.xylora.app.ui.theme.LocalXyloraAccent
import com.xylora.app.ui.theme.VShapes
import com.xylora.app.ui.theme.glass
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.xylora.app.data.network.AccountApi
import com.xylora.app.di.AppGraph
import com.xylora.app.domain.VideoItem
import com.xylora.app.ui.theme.VPalette

private const val LIKED = "VLLM"

/** The signed-in library: one folder per list, opened one at a time. */
@Composable
fun AccountLibrary(graph: AppGraph, onOpenVideo: (String) -> Unit) {
    val api = remember { AccountApi(graph.session, graph.http.okHttpClient) }
    var name by remember { mutableStateOf<String?>(null) }
    var lists by remember { mutableStateOf(listOf(LIKED to "Liked songs")) }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    var songs by remember { mutableStateOf<List<VideoItem>?>(null) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        name = api.name()
        lists = listOf(LIKED to "Liked songs") + api.playlists().filter { it.first != LIKED }
    }
    LaunchedEffect(open, attempt) {
        songs = null
        failed = false
        val id = open ?: return@LaunchedEffect
        val result = api.songsOrNull(id)
        failed = result == null
        songs = result.orEmpty()
    }
    BackHandler(enabled = open != null) { open = null }

    fun play(all: List<VideoItem>, song: VideoItem) {
        graph.repo.rememberAll(all)
        PlayQueue.items = all
        onOpenVideo(song.id)
    }

    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .glass(VShapes.Large).padding(vertical = 12.dp)
    ) {
        val current = open
        if (current == null) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp)) {
                Text("YouTube Music", style = MaterialTheme.typography.titleLarge, color = VPalette.TextPrimary, fontWeight = FontWeight.Bold)
                name?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary) }
            }
            lists.forEach { (id, title) ->
                Row(
                    Modifier.fillMaxWidth().clickable { songs = null; open = id }.padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(48.dp).clip(VShapes.Small).background(VPalette.SurfaceHigh), contentAlignment = Alignment.Center) {
                        Icon(
                            if (id == LIKED) Icons.Rounded.Favorite else Icons.Rounded.Folder,
                            contentDescription = null,
                            tint = LocalXyloraAccent.current.primary,
                        )
                    }
                    Text(
                        title, style = MaterialTheme.typography.titleSmall, color = VPalette.TextPrimary,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 14.dp),
                    )
                    Icon(Icons.Rounded.ChevronRight, contentDescription = null, tint = VPalette.TextTertiary)
                }
            }
        } else {
            val loaded = songs
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { open = null }) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "Back to folders", tint = VPalette.TextPrimary)
                }
                Text(
                    lists.firstOrNull { it.first == current }?.second ?: "Playlist",
                    style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                if (!loaded.isNullOrEmpty()) {
                    IconButton(onClick = { play(loaded, loaded.first()) }) {
                        Icon(Icons.Rounded.PlayArrow, contentDescription = "Play all", tint = LocalXyloraAccent.current.primary)
                    }
                }
            }
            val note = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            when {
                loaded == null -> LinearProgressIndicator(Modifier.fillMaxWidth().then(note))
                failed -> Column(note) {
                    Text("Couldn't load these songs. Try signing in again, or check the error log.", color = VPalette.TextSecondary)
                    TextButton(onClick = { attempt++ }) { Text("Retry") }
                }
                loaded.isEmpty() -> Text("No songs in this folder yet.", color = VPalette.TextSecondary, modifier = note)
                else -> loaded.forEach { song ->
                    Row(
                        Modifier.fillMaxWidth().clickable { play(loaded, song) }.padding(horizontal = 16.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AsyncImage(
                            model = song.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop,
                            modifier = Modifier.size(48.dp).clip(VShapes.Small).background(VPalette.SurfaceHigh),
                        )
                        Column(Modifier.weight(1f).padding(start = 14.dp)) {
                            Text(song.title, color = VPalette.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(song.channelName, style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
