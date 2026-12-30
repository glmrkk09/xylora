// Search rows, based on ReChord's SearchScreen (GPL-3.0).
package com.xylora.app.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.xylora.app.domain.VideoItem
import com.xylora.app.domain.formatDuration
import com.xylora.app.ui.components.artworkAt
import com.xylora.app.ui.player.rememberArtworkColor

@Composable
private fun Cover(item: VideoItem, size: Dp, corner: Dp, pixels: Int) {
    val shape = RoundedCornerShape(corner)
    AsyncImage(
        model = item.thumbnailUrl.artworkAt(pixels),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = Modifier.size(size).shadow(8.dp, shape).clip(shape)
            .background(Color.White.copy(alpha = 0.08f)),
    )
}

/** "Artist • 3:45", leaving out whatever the song does not have. */
private fun details(item: VideoItem): String = listOfNotNull(
    item.channelName.takeIf { it.isNotBlank() },
    item.durationSec.takeIf { it > 0 }?.let { formatDuration(it) },
).joinToString(" • ")

@Composable
internal fun SongRow(item: VideoItem, onClick: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val shape = RoundedCornerShape(18.dp)
    Row(
        Modifier.fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 4.dp)
            .clip(shape)
            .background(ink.copy(alpha = 0.05f))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cover(item, 60.dp, 12.dp, 240)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(2.dp))
            Text(
                details(item),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier.size(34.dp).clip(CircleShape).background(ink.copy(alpha = 0.1f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = "Play", tint = ink, modifier = Modifier.size(20.dp))
        }
    }
}

/** A large card washed in the colour of its own artwork. */
@Composable
internal fun TopResultCard(item: VideoItem, onPlay: () -> Unit) {
    val tint by animateColorAsState(rememberArtworkColor(item.thumbnailUrl.artworkAt(160)), tween(500), label = "topTint")
    val shape = RoundedCornerShape(26.dp)
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 10.dp)) {
        Text(
            "Top result",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(start = 6.dp, bottom = 10.dp),
        )
        Row(
            Modifier.fillMaxWidth()
                .clip(shape)
                .background(Brush.linearGradient(listOf(lerp(tint, Color.Black, 0.2f), lerp(tint, Color.Black, 0.72f))))
                .clickable(onClick = onPlay)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Cover(item, 112.dp, 18.dp, 480)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    item.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    details(item),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.75f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(12.dp))
                Box(
                    Modifier.size(46.dp).clip(CircleShape).background(Color.White),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = "Play", tint = Color.Black, modifier = Modifier.size(28.dp))
                }
            }
        }
    }
}
