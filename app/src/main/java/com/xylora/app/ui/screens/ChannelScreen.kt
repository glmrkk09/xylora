package com.xylora.app.ui.screens

import com.xylora.app.AppLog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.xylora.app.di.AppGraph
import com.xylora.app.domain.Channel
import com.xylora.app.domain.Playlist
import com.xylora.app.domain.VideoItem
import com.xylora.app.domain.formatCount
import com.xylora.app.ui.components.CategoryChip
import com.xylora.app.ui.components.ChannelAvatar
import com.xylora.app.ui.components.LoadingRow
import com.xylora.app.ui.components.PlaylistCardRow
import com.xylora.app.ui.components.VideoRow
import com.xylora.app.ui.theme.LocalXyloraAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

private val CHANNEL_TABS = listOf("Tracks" to "videos", "Live" to "live", "Playlists" to "playlists", "About" to "about")

@Composable
fun ChannelScreen(
    graph: AppGraph,
    channelId: String,
    onOpenVideo: (String) -> Unit,
    onOpenPlaylist: (String) -> Unit,
    onBack: () -> Unit
) {
    val accent = LocalXyloraAccent.current
    val scope = rememberCoroutineScope()
    var channel by remember { mutableStateOf<Channel?>(null) }
    var loadingChannel by remember { mutableStateOf(true) }
    var channelError by remember { mutableStateOf<String?>(null) }
    var selectedTab by remember { mutableStateOf("videos") }
    val videos = remember { mutableStateListOf<VideoItem>() }
    val playlists = remember { mutableStateListOf<Playlist>() }
    var nextToken by remember { mutableStateOf<Any?>(null) }
    var loadingTab by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    val subscribedIds by graph.db.subscriptionDao().observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val isSubscribed = subscribedIds.any { it.channelId == channelId }
    val listState = rememberLazyListState()

    LaunchedEffect(channelId, reload) {
        loadingChannel = true
        channelError = null
        val result = runCatching { graph.repo.channel(channelId) }
            .onFailure { AppLog.error("Channel", "Could not load channel", it) }
            .getOrNull()
        channel = result
        if (result == null) channelError = "Could not load channel. Tap retry."
        loadingChannel = false
    }

    suspend fun loadTab(reset: Boolean) {
        if (selectedTab == "about") return
        if (reset) {
            loadingTab = true
            videos.clear(); playlists.clear(); nextToken = null
        } else if (nextToken == null) return
        val result = runCatching { graph.repo.channelVideos(channelId, selectedTab, if (reset) null else nextToken) }
            .onFailure { AppLog.error("Channel", "Could not load channel videos", it) }
            .getOrNull()
        if (result != null) {
            if (reset) {
                videos.addAll(result.videos)
                playlists.addAll(result.playlists)
            } else {
                videos.addAll(result.videos.filter { v -> videos.none { it.id == v.id } })
                playlists.addAll(result.playlists.filter { p -> playlists.none { it.id == p.id } })
            }
            nextToken = result.next
        }
        loadingTab = false
    }

    LaunchedEffect(channelId, selectedTab) {
        loadTab(true)
    }

    LaunchedEffect(listState, selectedTab) {
        snapshotFlow {
            val total = listState.layoutInfo.totalItemsCount
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && last >= total - 3
        }.distinctUntilChanged().collect { near ->
            if (near && nextToken != null) loadTab(false)
        }
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
    ) {
        item(key = "top") {
            Box(modifier = Modifier.fillMaxWidth().height(150.dp)) {
                val banner = channel?.bannerUrl.orEmpty()
                if (banner.isNotBlank()) {
                    AsyncImage(
                        model = banner,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Brush.linearGradient(listOf(VPalette.SurfaceHigh, accent.soft, VPalette.Surface)))
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Brush.verticalGradient(listOf(Color(0x44000000), Color(0xEE0A0A0D))))
                )
                IconButton(
                    onClick = onBack,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(top = 34.dp, start = 8.dp)
                        .clip(VPalette.SurfaceHigh.let { VShapes.Pill })
                        .background(Color(0x99000000))
                ) {
                    Icon(Icons.Rounded.ArrowBack, contentDescription = "Back", tint = Color.White)
                }
            }
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.Bottom) {
                    ChannelAvatar(channel?.avatarUrl.orEmpty(), channel?.name.orEmpty(), size = 72.dp)
                    Spacer(Modifier.width(14.dp))
                    Column(modifier = Modifier.weight(1f).padding(bottom = 4.dp)) {
                        Text(
                            text = channel?.name ?: if (loadingChannel) "Loading…" else "Channel",
                            style = MaterialTheme.typography.headlineSmall,
                            color = VPalette.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        val meta = buildList {
                            channel?.subscriberCount?.takeIf { it > 0 }?.let { add("${formatCount(it)} subscribers") }
                            channel?.videoCount?.takeIf { it > 0 }?.let { add("${formatCount(it)} tracks") }
                        }.joinToString(" • ")
                        if (meta.isNotBlank()) {
                            Text(meta, style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                if (channel != null) {
                    val target = channel!!
                    if (isSubscribed) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val now = graph.repo.toggleSubscription(target)
                                    graph.messages.emit(if (now) "Subscribed to ${target.name}" else "Unsubscribed")
                                }
                            },
                            shape = VShapes.Pill,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.Check, contentDescription = null, tint = VPalette.TextPrimary, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("Subscribed", color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        Button(
                            onClick = {
                                scope.launch {
                                    graph.repo.subscribe(target)
                                    graph.messages.emit("Subscribed to ${target.name}")
                                }
                            },
                            shape = VShapes.Pill,
                            colors = ButtonDefaults.buttonColors(containerColor = accent.primary, contentColor = accent.onPrimary),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Subscribe", fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }

        item(key = "tabs") {
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(CHANNEL_TABS) { (label, key) ->
                    CategoryChip(label = label, selected = selectedTab == key, onClick = {
                        if (selectedTab != key) selectedTab = key
                    })
                }
            }
        }

        when {
            selectedTab == "about" -> item(key = "about") {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text("About", style = MaterialTheme.typography.titleLarge, color = VPalette.TextPrimary)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = channel?.description?.ifBlank { "No description provided." } ?: "No description provided.",
                        style = MaterialTheme.typography.bodyLarge,
                        color = VPalette.TextSecondary
                    )
                    Spacer(Modifier.height(14.dp))
                    Text("Channel ID: $channelId", style = MaterialTheme.typography.bodySmall, color = VPalette.TextTertiary)
                }
            }
            loadingTab && videos.isEmpty() && playlists.isEmpty() -> item(key = "loading") { LoadingRow("Loading ${selectedTab}…") }
            selectedTab == "playlists" && playlists.isEmpty() && !loadingTab -> item(key = "empty-playlists") {
                Text(
                    "No playlists on this channel yet.",
                    color = VPalette.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(24.dp)
                )
            }
            channelError != null && videos.isEmpty() && channel == null -> item(key = "error") {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Rounded.ErrorOutline, contentDescription = null, tint = accent.primary, modifier = Modifier.size(36.dp))
                    Spacer(Modifier.height(10.dp))
                    Text(channelError ?: "Failed", color = VPalette.TextSecondary)
                    Spacer(Modifier.height(10.dp))
                    OutlinedButton(onClick = { reload++ }, shape = VShapes.Pill) {
                        Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Retry")
                    }
                }
            }
            selectedTab == "playlists" -> items(playlists.distinctBy { it.id }, key = { "pl-${it.id}" }) { pl ->
                PlaylistCardRow(playlist = pl, onClick = { onOpenPlaylist(pl.id) })
            }
            videos.isEmpty() && !loadingTab -> item(key = "empty") {
                Text(
                    "No ${selectedTab} tracks found for this channel.",
                    color = VPalette.TextSecondary,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(24.dp)
                )
            }
            else -> {
                items(videos.distinctBy { it.id }, key = { "v-${it.id}" }) { item ->
                    VideoRow(item = item, onClick = { onOpenVideo(item.id) })
                }
                if (loadingTab) item(key = "more") { LoadingRow("Loading more…") }
            }
        }
        item(key = "bottom-space") { Spacer(Modifier.height(24.dp)) }
    }
}
