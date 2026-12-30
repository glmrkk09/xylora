package com.xylora.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.data.local.DownloadEntity
import com.xylora.app.data.prefs.AppSettings
import com.xylora.app.di.AppGraph
import com.xylora.app.download.DownloadScheduler
import com.xylora.app.ui.components.DownloadCard
import com.xylora.app.ui.components.EmptyState
import com.xylora.app.ui.components.ScreenHeader
import com.xylora.app.ui.theme.LocalVitreoAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import kotlinx.coroutines.launch

@Composable
fun DownloadsScreen(
    graph: AppGraph,
    onOpenVideo: (String) -> Unit,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val accent = LocalVitreoAccent.current
    val downloads by graph.db.downloadDao().observeAll().collectAsStateWithLifecycle(initialValue = emptyList())
    val settings by graph.prefs.settings.collectAsStateWithLifecycle(initialValue = AppSettings())

    var confirmDelete by remember { mutableStateOf(false) }
    var pendingDelete by remember { mutableStateOf<DownloadEntity?>(null) }
    // Saved, so a folder is still open when you come back from playing a song.
    var openFolders by rememberSaveable { mutableStateOf(ArrayList<String>()) }

    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            scope.launch {
                graph.prefs.setDownloadFolder(uri.toString())
                graph.messages.emit("Download folder updated")
            }
        }
    }

    val active = downloads.filter { it.state == DownloadEntity.ACTIVE || it.state == DownloadEntity.QUEUED || it.state == DownloadEntity.PAUSED }
    val completed = downloads.filter { it.state == DownloadEntity.DONE }
    val failed = downloads.filter { it.state == DownloadEntity.FAILED }
    val totalBytes = completed.sumOf { if (it.bytesTotal > 0) it.bytesTotal else it.bytesDone }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            containerColor = VPalette.SurfaceElevated,
            titleContentColor = VPalette.TextPrimary,
            textContentColor = VPalette.TextSecondary,
            title = { Text("Delete completed downloads?") },
            text = { Text("The downloaded files will be removed from this device.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    scope.launch {
                        DownloadScheduler.clearCompleted(context)
                        graph.messages.emit("Deleted completed downloads")
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            }
        )
    }

    pendingDelete?.let { entity ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            containerColor = VPalette.SurfaceElevated,
            titleContentColor = VPalette.TextPrimary,
            textContentColor = VPalette.TextSecondary,
            title = { Text("Delete download?") },
            text = { Text("\"${entity.title.ifBlank { entity.videoId }}\" will be removed from this device.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    scope.launch {
                        DownloadScheduler.cancel(context, entity.id)
                        graph.messages.emit("Download deleted")
                    }
                }) { Text("Delete") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Cancel") }
            }
        )
    }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenHeader(
            title = "Downloads",
            subtitle = when {
                downloads.isEmpty() -> "Your offline library"
                else -> "${completed.size} completed • ${active.size} active • ${formatStorage(totalBytes)}"
            },
            onBack = onBack,
            actions = {
                if (completed.isNotEmpty()) {
                    IconButton(onClick = { confirmDelete = true }) {
                        Icon(Icons.Rounded.DeleteSweep, contentDescription = "Delete completed", tint = VPalette.TextSecondary)
                    }
                }
            }
        )

        // Folder + parallelism summary card
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = { runCatching { folderPicker.launch(null) } },
                shape = VShapes.Pill
            ) {
                Icon(Icons.Rounded.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp), tint = VPalette.TextPrimary)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (settings.downloadFolder.isBlank()) "Hidden in app" else "Custom folder",
                    color = VPalette.TextPrimary,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = "${settings.parallelDownloads} parallel • ${settings.downloadQuality}p${if (settings.wifiOnlyDownloads) " • Wi-Fi only" else ""}",
                style = MaterialTheme.typography.labelSmall,
                color = VPalette.TextTertiary,
                maxLines = 2,
                modifier = Modifier.weight(1f)
            )
        }

        if (downloads.isEmpty()) {
            EmptyState(
                icon = Icons.Rounded.Download,
                title = "No downloads yet",
                message = "Open any track, tap Download on the now-playing screen, and it will be saved for offline listening.",
                actionLabel = "Back",
                onAction = onBack
            )
            return@Column
        }

        val card: @Composable (DownloadEntity, Modifier) -> Unit = { entity, modifier ->
            val group = downloads.filter { it.state == DownloadEntity.DONE && it.playlistName == entity.playlistName }
                .let { rows -> if (entity.playlistName.isBlank()) rows else rows.sortedBy { it.createdAt } }
            val done = entity.state == DownloadEntity.DONE
            Box(modifier) {
                DownloadCard(
                    entity = entity,
                    onPause = { scope.launch { DownloadScheduler.pause(context, entity.id) } },
                    onResume = {
                        scope.launch {
                            if (entity.state == DownloadEntity.FAILED) DownloadScheduler.retry(context, entity.id)
                            else DownloadScheduler.resume(context, entity.id)
                        }
                    },
                    onCancel = { scope.launch { DownloadScheduler.cancel(context, entity.id) } },
                    onRetry = { scope.launch { DownloadScheduler.retry(context, entity.id) } },
                    // A finished file asks before it is removed.
                    onDelete = {
                        if (done) pendingDelete = entity
                        else scope.launch { DownloadScheduler.cancel(context, entity.id) }
                    },
                    onOpen = {
                        if (done) {
                            val queue = group.map {
                                com.xylora.app.domain.VideoItem(
                                    id = it.videoId,
                                    title = it.title,
                                    channelName = it.channelName,
                                    thumbnailUrl = it.thumbnailUrl,
                                    durationSec = it.durationSec
                                )
                            }
                            graph.repo.rememberAll(queue)
                            com.xylora.app.playback.PlayQueue.items = queue
                            onOpenVideo(entity.videoId)
                        }
                    }
                )
            }
        }
        // Each playlist is a folder, in its own order. Single tracks are listed under the folders.
        val folders = downloads.filter { it.playlistName.isNotBlank() }.groupBy { it.playlistName }.toSortedMap()
        val singles = downloads.filter { it.playlistName.isBlank() }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp)
        ) {
            folders.forEach { (name, rows) ->
                val open = name in openFolders
                item(key = "folder-$name") {
                    FolderRow(
                        name = name,
                        done = rows.count { it.state == DownloadEntity.DONE },
                        total = rows.size,
                        open = open,
                        onClick = {
                            openFolders = ArrayList(if (open) openFolders - name else openFolders + name)
                        }
                    )
                }
                if (open) {
                    items(rows.sortedBy { it.createdAt }, key = { it.id }) { entity ->
                        card(entity, Modifier.padding(start = 20.dp))
                    }
                }
            }

            val sections = listOf(
                "In progress" to singles.filter { it.state != DownloadEntity.DONE && it.state != DownloadEntity.FAILED },
                "Failed" to singles.filter { it.state == DownloadEntity.FAILED },
                "Downloaded" to singles.filter { it.state == DownloadEntity.DONE }
            )
            sections.forEach { (label, rows) ->
                if (rows.isNotEmpty()) {
                    item(key = "header-$label") { SectionLabel(label, "${rows.size}") }
                    items(rows, key = { it.id }) { entity -> card(entity, Modifier) }
                }
            }
        }
    }
}

@Composable
private fun FolderRow(name: String, done: Int, total: Int, open: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            if (open) Icons.Rounded.FolderOpen else Icons.Rounded.Folder,
            contentDescription = if (open) "Close folder" else "Open folder",
            tint = LocalVitreoAccent.current.primary,
            modifier = Modifier.size(32.dp)
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                name,
                style = MaterialTheme.typography.titleMedium,
                color = VPalette.TextPrimary,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                if (done == total) "$total songs" else "$done of $total downloaded",
                style = MaterialTheme.typography.bodySmall,
                color = VPalette.TextSecondary
            )
        }
    }
}

@Composable
private fun SectionLabel(title: String, count: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary, fontWeight = FontWeight.Bold)
        Text(count, style = MaterialTheme.typography.labelMedium, color = LocalVitreoAccent.current.primary)
    }
}

private fun formatStorage(bytes: Long): String = when {
    bytes <= 0L -> "0 MB"
    bytes >= 1L shl 30 -> String.format("%.2f GB", bytes / (1L shl 30).toDouble())
    else -> String.format("%.1f MB", bytes / (1L shl 20).toDouble())
}
