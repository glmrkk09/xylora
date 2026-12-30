package com.xylora.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.xylora.app.di.AppGraph
import com.xylora.app.domain.SearchFilter
import com.xylora.app.domain.VideoItem
import com.xylora.app.party.PartyClient
import com.xylora.app.party.PartyTrack
import com.xylora.app.ui.theme.LocalXyloraAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/** Whether the song picker is open over the room. */
val LocalRoomBrowsing = compositionLocalOf<MutableState<Boolean>> { error("No room") }

/** Pick songs without leaving the room: suggestions first, search as you type. */
@Composable
fun RoomBrowse(graph: AppGraph, party: PartyClient.State, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var songs by remember { mutableStateOf(emptyList<VideoItem>()) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val canAdd = party.live && !party.controlsLocked

    BackHandler(onBack = onClose)

    LaunchedEffect(query, attempt) {
        loading = true
        failed = false
        val text = query.trim()
        if (text.isNotEmpty()) delay(400)
        val result = runCatching {
            if (text.isEmpty()) graph.repo.feedPage("All", null) else graph.repo.searchPage(text, SearchFilter.VIDEOS, null)
        }.getOrNull()
        ensureActive()
        songs = result?.videos.orEmpty().filter { !it.isShort }.distinctBy { it.id }
        failed = result == null
        loading = false
    }

    fun track(video: VideoItem) = PartyTrack(
        videoId = video.id,
        title = video.title,
        artist = video.channelName,
        thumbnailUrl = video.thumbnailUrl,
        durationMs = video.durationSec.takeIf { it > 0 }?.times(1000L),
    )

    fun playNow(video: VideoItem) {
        graph.repo.remember(video)
        PartyClient.setTrack(track(video), 0L, true)
        PartyClient.updateQueue(party.queue.items.filter { it.videoId != video.id })
        onClose()
    }

    fun add(video: VideoItem) {
        // With nothing playing there is nothing to wait behind.
        if (party.playback.track == null) return playNow(video)
        graph.repo.remember(video)
        val queue = PartyClient.state.value.queue.items
        if (queue.none { it.videoId == video.id }) PartyClient.updateQueue(queue + track(video))
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().imePadding()) {
        Row(Modifier.padding(start = 20.dp, end = 8.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Add songs", style = MaterialTheme.typography.headlineMedium, color = VPalette.TextPrimary, modifier = Modifier.weight(1f))
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, contentDescription = "Close", tint = VPalette.TextPrimary) }
        }
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            placeholder = { Text("Search songs or artists") },
            leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
            singleLine = true,
            shape = VShapes.Pill,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        )
        Text(
            if (canAdd) "Tap a song to play it now, or + to play it later." else "You can't add songs right now.",
            style = MaterialTheme.typography.bodySmall,
            color = VPalette.TextSecondary,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp),
        )
        if (loading) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp), color = LocalXyloraAccent.current.primary)
        if (!loading && songs.isEmpty()) {
            Column(Modifier.padding(20.dp)) {
                Text(if (failed) "Couldn't load songs. Check your connection." else "No songs found. Try another name.", color = VPalette.TextPrimary)
                if (failed) TextButton(onClick = { attempt++ }) { Text("Retry") }
            }
        }
        LazyColumn(contentPadding = PaddingValues(top = 6.dp, bottom = 120.dp), modifier = Modifier.fillMaxSize()) {
            items(songs, key = { it.id }) { video ->
                val queued = party.queue.items.any { it.videoId == video.id }
                Row(
                    Modifier.animateItem().fillMaxWidth().clickable(enabled = canAdd) { playNow(video) }.padding(start = 20.dp, end = 8.dp, top = 7.dp, bottom = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AsyncImage(model = video.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.size(56.dp).clip(VShapes.Small).background(VPalette.SurfaceHigh))
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(video.title, style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(video.channelName, style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { add(video) }, enabled = canAdd && !queued) {
                        Icon(
                            if (queued) Icons.Rounded.Check else Icons.Rounded.Add,
                            contentDescription = if (queued) "Added" else "Add ${video.title}",
                            tint = if (queued) LocalXyloraAccent.current.primary else VPalette.TextPrimary,
                        )
                    }
                }
            }
        }
    }
}
