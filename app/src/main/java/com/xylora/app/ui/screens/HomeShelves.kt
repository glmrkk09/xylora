package com.xylora.app.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.xylora.app.domain.VideoItem
import com.xylora.app.ui.theme.LocalXyloraGlass
import com.xylora.app.ui.theme.VPalette

/** The violet-to-magenta of the Xylora logo. */
private val Brand = Brush.linearGradient(listOf(Color(0xFF7B2FF7), Color(0xFFE62BD8)))
private val BrandBright = Color(0xFFD06BFF)

/** Which song is loaded in the player, and whether it is sounding. */
data class NowState(val id: String?, val playing: Boolean)

@Composable
private fun Equalizer(playing: Boolean, modifier: Modifier = Modifier) {
    val move = playing && !LocalXyloraGlass.current.reducedMotion
    val heights = if (move) {
        val loop = rememberInfiniteTransition(label = "equalizer")
        listOf(420, 300, 520).map { ms ->
            val h by loop.animateFloat(
                0.25f, 1f,
                infiniteRepeatable(tween(ms, easing = LinearEasing), RepeatMode.Reverse),
                label = "bar"
            )
            h
        }
    } else listOf(0.45f, 0.8f, 0.6f)
    Canvas(modifier) {
        val w = size.width / 5f
        heights.forEachIndexed { i, h ->
            drawRoundRect(
                Color.White,
                topLeft = Offset(i * 2 * w, size.height * (1f - h)),
                size = Size(w, size.height * h),
                cornerRadius = CornerRadius(w / 2)
            )
        }
    }
}

/** Cover art that shows an equalizer while its song is the one loaded. */
@Composable
private fun Cover(item: VideoItem, now: NowState, show: Boolean, modifier: Modifier, corner: Dp = 10.dp) {
    Box(
        modifier.clip(RoundedCornerShape(corner)).background(VPalette.SurfaceHigh),
        contentAlignment = Alignment.Center
    ) {
        if (show) {
            AsyncImage(item.thumbnailUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        if (now.id == item.id) {
            Box(Modifier.fillMaxSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                Equalizer(now.playing, Modifier.size(22.dp))
            }
        }
    }
}

@Composable
private fun Title(item: VideoItem, now: NowState) {
    Text(
        item.title,
        style = MaterialTheme.typography.titleSmall,
        color = if (now.id == item.id) BrandBright else VPalette.TextPrimary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
    Text(
        item.channelName,
        style = MaterialTheme.typography.bodySmall,
        color = VPalette.TextSecondary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
fun SectionHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.headlineMedium,
        fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
        color = VPalette.TextPrimary,
        modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 34.dp, bottom = 14.dp)
    )
}

/** The big cover at the top of Home. */
@Composable
fun FeaturedSong(item: VideoItem, now: NowState, showArtwork: Boolean, onClick: () -> Unit) {
    Box(
        Modifier
            .padding(horizontal = 16.dp)
            .fillMaxWidth()
            .aspectRatio(1f)
            .shadow(18.dp, RoundedCornerShape(28.dp), spotColor = BrandBright)
            .clip(RoundedCornerShape(28.dp))
            .background(VPalette.SurfaceHigh)
            .clickable(onClick = onClick)
    ) {
        if (showArtwork) {
            AsyncImage(item.thumbnailUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        }
        Box(
            Modifier.fillMaxSize()
                .background(Brush.verticalGradient(0.4f to Color.Transparent, 1f to Color(0xF2000000)))
        )
        Row(
            Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(18.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.headlineMedium,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    item.channelName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(12.dp))
            Box(Modifier.size(56.dp).clip(CircleShape).background(Brand), contentAlignment = Alignment.Center) {
                if (now.id == item.id) Equalizer(now.playing, Modifier.size(22.dp))
                else Icon(Icons.Rounded.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(34.dp))
            }
        }
    }
}

/** Four-high columns that swipe sideways. */
@Composable
fun QuickPicks(items: List<VideoItem>, now: NowState, showArtwork: Boolean, onOpen: (String) -> Unit) {
    val rows = minOf(4, items.size)
    LazyHorizontalGrid(
        rows = GridCells.Fixed(rows),
        modifier = Modifier.fillMaxWidth().height(64.dp * rows),
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        items(items, key = { it.id }) { item ->
            Row(
                Modifier.width(290.dp).clickable { onOpen(item.id) },
                verticalAlignment = Alignment.CenterVertically
            ) {
                Cover(item, now, showArtwork, Modifier.size(52.dp), 8.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) { Title(item, now) }
            }
        }
    }
}

/** A sideways shelf of square album covers. */
@Composable
fun CoverShelf(items: List<VideoItem>, now: NowState, showArtwork: Boolean, onOpen: (String) -> Unit) {
    LazyRow(
        contentPadding = PaddingValues(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        items(items, key = { it.id }) { item ->
            Column(Modifier.width(150.dp).clickable { onOpen(item.id) }) {
                Cover(item, now, showArtwork, Modifier.size(150.dp), 16.dp)
                Spacer(Modifier.height(8.dp))
                Title(item, now)
            }
        }
    }
}

@Composable
fun SongRow(item: VideoItem, now: NowState, showArtwork: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Cover(item, now, showArtwork, Modifier.size(56.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) { Title(item, now) }
        if (item.durationSec > 0) {
            Spacer(Modifier.width(10.dp))
            Text(
                com.xylora.app.domain.formatDuration(item.durationSec),
                style = MaterialTheme.typography.labelMedium,
                color = VPalette.TextTertiary
            )
        }
    }
}
