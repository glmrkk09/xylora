package com.xylora.app.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xylora.app.domain.VideoItem
import com.xylora.app.ui.theme.VPalette

/** Tick the videos to download. Everything starts ticked. */
@Composable
fun PlaylistDownloadDialog(
    videos: List<VideoItem>,
    loadingMore: Boolean,
    onDismiss: () -> Unit,
    onDownload: (List<VideoItem>) -> Unit
) {
    // Remember what was unticked, so videos that load later arrive ticked.
    var skipped by remember { mutableStateOf(emptySet<String>()) }
    val unique = videos.distinctBy { it.id }
    val picked = unique.filter { it.id !in skipped }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = VPalette.SurfaceElevated,
        titleContentColor = VPalette.TextPrimary,
        textContentColor = VPalette.TextSecondary,
        title = { Text("Download playlist") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { skipped = emptySet() }) { Text("Select all") }
                    TextButton(onClick = { skipped = unique.map { it.id }.toSet() }) { Text("Deselect all") }
                }
                Text(
                    "${picked.size} of ${unique.size} selected" + if (loadingMore) " • loading more…" else "",
                    style = MaterialTheme.typography.labelMedium
                )
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(unique, key = { it.id }) { video ->
                        val toggle = {
                            skipped = if (video.id in skipped) skipped - video.id else skipped + video.id
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable(onClick = toggle).padding(vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(checked = video.id !in skipped, onCheckedChange = { toggle() })
                            Text(
                                video.title,
                                color = VPalette.TextPrimary,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onDownload(picked) }, enabled = picked.isNotEmpty() && !loadingMore) {
                Text("Download (${picked.size})")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
