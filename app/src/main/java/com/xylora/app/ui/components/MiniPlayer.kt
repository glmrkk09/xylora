package com.xylora.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.media3.common.Player
import coil.compose.AsyncImage
import com.xylora.app.di.AppGraph
import com.xylora.app.playback.ExoBuilder
import com.xylora.app.playback.PlaybackControls
import com.xylora.app.playback.PlaybackService
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import kotlinx.coroutines.delay

/** The track still playing after its page was left, or null. */
object MiniPlayerState {
    var videoId by mutableStateOf<String?>(null)
}

/** Floating glass mini player: artwork, title, play/pause, next, close and a progress hairline. */
@Composable
fun MiniPlayer(graph: AppGraph, videoId: String, onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val player = remember { ExoBuilder.player(context) }
    var playing by remember { mutableStateOf(player.isPlaying) }
    var progress by remember { mutableFloatStateOf(0f) }
    var title by remember(videoId) { mutableStateOf(graph.repo.cached(videoId)?.title.orEmpty()) }
    var artist by remember(videoId) { mutableStateOf(graph.repo.cached(videoId)?.channelName.orEmpty()) }
    var art by remember(videoId) { mutableStateOf(graph.repo.cached(videoId)?.thumbnailUrl.orEmpty()) }

    LaunchedEffect(videoId) {
        var ticks = 0
        while (true) {
            playing = player.isPlaying
            val duration = player.duration
            progress = if (duration > 0) (player.currentPosition.toFloat() / duration).coerceIn(0f, 1f) else 0f
            if (title.isBlank()) {
                val meta = player.mediaMetadata
                title = meta.title?.toString().orEmpty()
                artist = meta.artist?.toString().orEmpty()
                art = meta.artworkUri?.toString().orEmpty()
            }
            if (playing && ++ticks % 20 == 0) persistProgress(graph, videoId, player)
            delay(250)
        }
    }

    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(closing) {
        if (closing) {
            persistProgress(graph, videoId, player)
            player.stop()
            player.clearMediaItems()
            PlaybackService.stop(context)
            MiniPlayerState.videoId = null
        }
    }

    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier = modifier
            .clip(shape)
            .liquidGlass(shape = shape)
            .border(GLASS_EDGE_WIDTH, GLASS_EDGE_COLOR, shape)
            .clickable(onClick = onOpen)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (art.isNotBlank()) {
                AsyncImage(
                    model = art,
                    contentDescription = null,
                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp))
                )
            } else {
                Box(
                    modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(VPalette.SurfaceHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = VPalette.TextSecondary)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    title.ifBlank { "Now playing" },
                    style = MaterialTheme.typography.titleSmall,
                    color = VPalette.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = VPalette.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = {
                if (player.isPlaying) player.pause() else {
                    if (player.playbackState == Player.STATE_ENDED) player.seekTo(0L)
                    player.play()
                }
                playing = !playing
            }) {
                Icon(
                    if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    contentDescription = if (playing) "Pause" else "Play",
                    tint = VPalette.TextPrimary
                )
            }
            IconButton(onClick = { PlaybackControls.background?.invoke() }) {
                Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = VPalette.TextPrimary)
            }
            IconButton(onClick = { closing = true }) {
                Icon(Icons.Rounded.Close, contentDescription = "Close", tint = VPalette.TextSecondary)
            }
        }
        Box(modifier = Modifier.fillMaxWidth().height(2.dp).background(Color.White.copy(alpha = 0.08f))) {
            Box(modifier = Modifier.fillMaxWidth(progress.coerceIn(0f, 1f)).height(2.dp).background(Color.White.copy(alpha = 0.85f)))
        }
    }
}


private suspend fun persistProgress(graph: AppGraph, videoId: String, player: Player) {
    val position = player.currentPosition
    if (position > 0) {
        runCatching { graph.repo.saveProgress(videoId, position, player.duration.coerceAtLeast(0L)) }
    }
}
