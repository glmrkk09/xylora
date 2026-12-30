package com.xylora.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.data.local.WatchProgressEntity
import com.xylora.app.di.AppGraph
import com.xylora.app.domain.VideoItem
import com.xylora.app.domain.formatDuration
import com.xylora.app.ui.components.EmptyState
import com.xylora.app.ui.components.ScreenHeader
import com.xylora.app.ui.components.VideoRow
import com.xylora.app.ui.theme.LocalVitreoAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import kotlinx.coroutines.launch

@Composable
fun HistoryScreen(
    graph: AppGraph,
    onOpenVideo: (String) -> Unit,
    onBack: (() -> Unit)?
) {
    val accent = LocalVitreoAccent.current
    val scope = rememberCoroutineScope()
    val history by graph.db.watchProgressDao().observeAll().collectAsStateWithLifecycle(initialValue = emptyList())

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background),
        contentPadding = PaddingValues(bottom = 28.dp)
    ) {
        item(key = "header") {
            ScreenHeader(title = "History", subtitle = "${history.size} played", onBack = onBack)
        }
        if (history.isEmpty()) {
            item(key = "empty") {
                EmptyState(
                    icon = Icons.Rounded.History,
                    title = "No listening history",
                    message = "Tracks you play show up here."
                )
            }
        } else {
            item(key = "clear") {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.End
                ) {
                    Text(
                        "Clear all",
                        style = MaterialTheme.typography.labelMedium,
                        color = accent.primary,
                        modifier = Modifier
                            .clip(VShapes.Pill)
                            .clickable { scope.launch { graph.db.watchProgressDao().clear() } }
                            .padding(8.dp)
                    )
                }
            }
            items(history, key = { it.videoId }) { row ->
                HistoryRow(
                    row = row,
                    onClick = { onOpenVideo(row.videoId) },
                    onRemove = { scope.launch { graph.db.watchProgressDao().delete(row.videoId) } }
                )
            }
        }
    }
}

@Composable
private fun HistoryRow(row: WatchProgressEntity, onClick: () -> Unit, onRemove: () -> Unit) {
    val accent = LocalVitreoAccent.current
    val fraction = if (row.durationMs > 0) (row.positionMs.toFloat() / row.durationMs).coerceIn(0f, 1f) else 0f
    val status = when {
        fraction >= 0.95f -> "Played"
        else -> "Stopped at ${formatDuration((row.positionMs / 1000).toInt())}"
    }
    val item = VideoItem(
        id = row.videoId,
        title = row.title.ifBlank { "Video ${row.videoId}" },
        channelName = row.channelName,
        thumbnailUrl = row.thumbnailUrl.ifBlank { "https://i.ytimg.com/vi/${row.videoId}/mqdefault.jpg" },
        durationSec = (row.durationMs / 1000).toInt()
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(modifier = Modifier.weight(1f)) {
            VideoRow(
                item = item,
                onClick = onClick,
                showDuration = row.durationMs > 0,
                trailing = {
                    Text(status, style = MaterialTheme.typography.labelSmall, color = accent.primary)
                    Box(
                        modifier = Modifier
                            .padding(top = 4.dp)
                            .fillMaxWidth()
                            .height(3.dp)
                            .clip(VShapes.Pill)
                            .background(VPalette.SurfaceHigh)
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .height(3.dp)
                                .background(accent.primary)
                        )
                    }
                }
            )
        }
        IconButton(onClick = onRemove) {
            Icon(Icons.Rounded.Close, contentDescription = "Remove", tint = VPalette.TextTertiary, modifier = Modifier.size(18.dp))
        }
    }
}
