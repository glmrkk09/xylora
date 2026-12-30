package com.xylora.app.ui.screens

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

@Composable
fun AccountLibrary(graph: AppGraph, onOpenVideo: (String) -> Unit) {
    val api = remember { AccountApi(graph.session, graph.http.okHttpClient) }
    var name by remember { mutableStateOf<String?>(null) }
    var lists by remember { mutableStateOf(listOf("VLLM" to "Liked songs")) }
    var open by remember { mutableStateOf("VLLM") }
    var songs by remember { mutableStateOf<List<VideoItem>?>(null) }
    LaunchedEffect(Unit) {
        name = api.name()
        lists = listOf("VLLM" to "Liked songs") + api.playlists().filter { it.first != "VLLM" }
    }
    LaunchedEffect(open) { songs = null; songs = api.songs(open) }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
        Text(name?.let { "Signed in as $it" } ?: "Your YouTube Music", style = MaterialTheme.typography.titleLarge, color = VPalette.TextPrimary)
        lists.forEach { (id, title) ->
            Text(title, style = MaterialTheme.typography.titleSmall,
                color = if (id == open) VPalette.TextPrimary else VPalette.TextSecondary,
                modifier = Modifier.fillMaxWidth().clickable { open = id }.padding(vertical = 10.dp))
            if (id == open) {
                val loaded = songs
                if (loaded == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (loaded.isEmpty()) Text("No songs came back. Check the error log.", color = VPalette.TextSecondary)
                else loaded.forEach { song ->
                    Column(Modifier.fillMaxWidth().clickable { onOpenVideo(song.id) }.padding(start = 12.dp, top = 6.dp, bottom = 6.dp)) {
                        Text(song.title, color = VPalette.TextPrimary, maxLines = 1)
                        Text(song.channelName, style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary, maxLines = 1)
                    }
                }
            }
        }
    }
}
