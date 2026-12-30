package com.xylora.app.ui.screens

import androidx.compose.material.icons.rounded.Close
import com.xylora.app.AppLog
import androidx.compose.material.icons.rounded.Download
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.data.prefs.AppSettings
import com.xylora.app.download.DownloadScheduler
import com.xylora.app.ui.components.PlaylistDownloadDialog
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PlayArrow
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xylora.app.di.AppGraph
import com.xylora.app.domain.VideoItem
import com.xylora.app.domain.formatCount
import com.xylora.app.domain.formatDuration
import com.xylora.app.ui.components.DurationChip
import com.xylora.app.ui.components.EmptyState
import com.xylora.app.ui.components.LoadingRow
import com.xylora.app.ui.components.ScreenHeader
import com.xylora.app.ui.components.Thumbnail
import com.xylora.app.ui.components.VideoRow
import com.xylora.app.ui.theme.LocalXyloraAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun PlaylistScreen(
    graph: AppGraph,
    playlistId: String,
    onOpenVideo: (String, List<VideoItem>) -> Unit,
    onBack: () -> Unit
) {
    val accent = LocalXyloraAccent.current
    val scope = rememberCoroutineScope()
    val isWatchLater = playlistId == "@watchlater"
    val isLocal = playlistId.startsWith("local:")

    val videos = remember { mutableStateListOf<VideoItem>() }
    var title by remember { mutableStateOf(if (isWatchLater) "Listen later" else if (isLocal) "Playlist" else "Playlist") }
    var channelName by remember { mutableStateOf(if (isWatchLater) "Saved by you" else "") }
    var cover by remember { mutableStateOf("") }
    var nextToken by remember { mutableStateOf<Any?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val listState = rememberLazyListState()
    var picking by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val settings by graph.prefs.settings.collectAsStateWithLifecycle(initialValue = AppSettings())

    suspend fun loadLocal() {
        loading = true
        videos.clear()
        if (isWatchLater) {
            val rows = graph.db.libraryDao().getWatchLater()
            videos.addAll(rows.map { r ->
                VideoItem(
                    id = r.videoId,
                    title = r.title,
                    channelName = r.channelName,
                    thumbnailUrl = r.thumbnailUrl,
                    durationSec = r.durationSec
                )
            })
        } else {
            val id = playlistId
            val pl = graph.db.libraryDao().getPlaylist(id)
            title = pl?.title ?: "Playlist"
            channelName = "Local playlist"
            val rows = graph.db.libraryDao().getPlaylistVideos(id)
            videos.addAll(rows.map { r ->
                VideoItem(
                    id = r.videoId,
                    title = r.title,
                    channelName = r.channelName,
                    thumbnailUrl = r.thumbnailUrl,
                    durationSec = r.durationSec
                )
            })
        }
        cover = videos.firstOrNull()?.thumbnailUrl.orEmpty()
        error = null
        loading = false
    }

    suspend fun loadRemote(reset: Boolean) {
        if (reset) {
            loading = true
            error = null
            videos.clear()
            nextToken = null
        } else {
            if (loadingMore || nextToken == null) return
            loadingMore = true
        }
        val detail = runCatching { graph.repo.playlist(playlistId, if (reset) null else nextToken) }
            .onFailure { AppLog.error("Playlist", "Could not load playlist", it) }
            .getOrNull()
        if (detail != null) {
            title = detail.title.ifBlank { title }
            channelName = detail.channelName
            cover = detail.thumbnailUrl.ifBlank { detail.videos.firstOrNull()?.thumbnailUrl.orEmpty() }
            if (reset) videos.addAll(detail.videos)
            else videos.addAll(detail.videos.filter { v -> videos.none { it.id == v.id } })
            nextToken = detail.next
        } else if (reset) {
            error = "Could not load this playlist. Check your connection."
        }
        loading = false
        loadingMore = false
    }

    LaunchedEffect(playlistId, reload) {
        if (isWatchLater || isLocal) loadLocal() else loadRemote(true)
    }

    LaunchedEffect(listState, playlistId) {
        snapshotFlow {
            val total = listState.layoutInfo.totalItemsCount
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && last >= total - 3
        }.distinctUntilChanged().collect { near ->
            if (near && nextToken != null && !isWatchLater && !isLocal) loadRemote(false)
        }
    }

    if (picking) {
        // A long online playlist arrives in pages: fetch the rest so "all" means all.
        LaunchedEffect(Unit) {
            var pages = 0
            while (nextToken != null && pages++ < 50) {
                if (loadingMore) {
                    kotlinx.coroutines.delay(200)
                    continue
                }
                val before = videos.size
                loadRemote(false)
                if (videos.size == before) break
            }
        }
        PlaylistDownloadDialog(
            videos = videos.toList(),
            loadingMore = loadingMore,
            onDismiss = { picking = false },
            onDownload = { chosen ->
                picking = false
                val name = title
                val quality = settings.downloadQuality
                // Not tied to this screen, so leaving it doesn't cut the queueing short.
                kotlinx.coroutines.GlobalScope.launch {
                    runCatching { DownloadScheduler.enqueuePlaylist(context.applicationContext, name, chosen, quality) }
                        .onSuccess { graph.messages.emit(if (it > 0) "Queued $it downloads" else "Already downloaded or queued") }
                        .onFailure { AppLog.error("Download", "Could not queue playlist $name", it) }
                }
            }
        )
    }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenHeader(
            title = title,
            subtitle = when {
                videos.isNotEmpty() -> "${videos.size}${if (nextToken != null) "+" else ""} tracks" + if (channelName.isNotBlank()) " • $channelName" else ""
                else -> channelName
            },
            onBack = onBack
        )

        when {
            loading -> LoadingRow("Loading playlist…")
            error != null && videos.isEmpty() -> EmptyState(
                icon = Icons.Rounded.ErrorOutline,
                title = "Playlist unavailable",
                message = error ?: "",
                actionLabel = "Retry",
                onAction = { reload++ }
            )
            videos.isEmpty() -> EmptyState(
                icon = Icons.Rounded.PlayArrow,
                title = "Empty playlist",
                message = if (isWatchLater) "Tracks you save for later will appear here." else "Add tracks to this playlist from the now-playing screen.",
                actionLabel = if (isWatchLater) null else "Refresh",
                onAction = if (isWatchLater) null else ({ reload++ })
            )
            else -> LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                item(key = "hero") {
                    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(190.dp)
                        ) {
                            Thumbnail(videos.first().thumbnailUrl.ifBlank { cover }, Modifier.fillMaxSize(), title, cornerRadius = 16.dp)
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .clip(VShapes.Large)
                                    .background(Color(0x66000000))
                            )
                            Column(modifier = Modifier.align(Alignment.BottomStart).padding(16.dp)) {
                                Text(title, style = MaterialTheme.typography.headlineSmall, color = Color.White, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Spacer(Modifier.height(4.dp))
                                val totalDur = videos.sumOf { it.durationSec }
                                Text(
                                    text = listOfNotNull(
                                        channelName.takeIf { it.isNotBlank() },
                                        "${videos.size} tracks",
                                        formatDuration(totalDur).takeIf { totalDur > 0 }
                                    ).joinToString(" • "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = Color(0xFFDDDDDD),
                                    maxLines = 1
                                )
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = { videos.firstOrNull()?.let { onOpenVideo(it.id, videos.toList()) } },
                                shape = VShapes.Pill,
                                colors = ButtonDefaults.buttonColors(containerColor = accent.primary, contentColor = accent.onPrimary),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Play all", fontWeight = FontWeight.SemiBold)
                            }
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val reversed = videos.reversed()
                                        if (isWatchLater) {
                                            graph.db.libraryDao().upsertWatchLaterAll(reversed.mapIndexed { i, v ->
                                                com.xylora.app.data.local.WatchLaterEntity(
                                                    videoId = v.id, title = v.title, channelName = v.channelName,
                                                    thumbnailUrl = v.thumbnailUrl, durationSec = v.durationSec,
                                                    position = i, addedAt = System.currentTimeMillis()
                                                )
                                            })
                                        }
                                        videos.clear()
                                        videos.addAll(reversed)
                                        graph.messages.emit("Play order reversed")
                                    }
                                },
                                shape = VShapes.Pill
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("Reverse")
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedButton(
                            onClick = { picking = true },
                            shape = VShapes.Pill,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Download playlist")
                        }
                    }
                }
                itemsIndexed(videos.distinctBy { it.id }, key = { _, v -> v.id }) { index, item ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = "${index + 1}",
                            style = MaterialTheme.typography.labelMedium,
                            color = VPalette.TextTertiary,
                            modifier = Modifier.width(28.dp).padding(start = 12.dp)
                        )
                        VideoRow(
                            item = item,
                            onClick = { onOpenVideo(item.id, videos.toList()) },
                            modifier = Modifier.weight(1f),
                            trailing = if (!isWatchLater) null else ({
                                IconButton(onClick = {
                                    scope.launch {
                                        graph.db.libraryDao().deleteWatchLater(item.id)
                                        videos.removeAll { it.id == item.id }
                                    }
                                }) {
                                    Icon(androidx.compose.material.icons.Icons.Rounded.Close, contentDescription = "Remove from Listen later", tint = VPalette.TextSecondary)
                                }
                            })
                        )
                    }
                }
                if (loadingMore) item(key = "more") { LoadingRow("Loading more…") }
                item(key = "space") { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}
