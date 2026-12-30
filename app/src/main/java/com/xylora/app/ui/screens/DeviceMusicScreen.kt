package com.xylora.app.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.xylora.app.data.local.DeviceMusic
import com.xylora.app.di.AppGraph
import com.xylora.app.domain.VideoItem
import com.xylora.app.playback.PlayQueue
import com.xylora.app.ui.components.EmptyState
import com.xylora.app.ui.components.ScreenHeader
import com.xylora.app.ui.components.VideoRow
import com.xylora.app.ui.theme.VShapes

@Composable
fun DeviceMusicScreen(graph: AppGraph, onOpenVideo: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var allowed by remember { mutableStateOf(DeviceMusic.allowed(context)) }
    var songs by remember { mutableStateOf<List<VideoItem>?>(null) }
    var filter by rememberSaveable { mutableStateOf("") }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = it }

    LaunchedEffect(owner, allowed) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            allowed = DeviceMusic.allowed(context)
            if (allowed) {
                songs = DeviceMusic.all(context).also(graph.repo::rememberAll)
            }
        }
    }

    val shown = songs.orEmpty().filter {
        it.title.contains(filter, ignoreCase = true) || it.channelName.contains(filter, ignoreCase = true)
    }

    fun play(list: List<VideoItem>) {
        val first = list.firstOrNull() ?: return
        PlayQueue.items = list
        onOpenVideo(first.id)
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenHeader(
            title = "On this phone",
            subtitle = songs?.let { "${it.size} songs" } ?: "Your music files",
            onBack = onBack,
        )
        when {
            !allowed -> EmptyState(
                icon = Icons.Rounded.LibraryMusic,
                title = "Import your music",
                message = "Allow access to music and audio. If nothing happens, turn it on in the app's system settings.",
                actionLabel = "Allow",
                onAction = { request.launch(DeviceMusic.permission) },
            )
            songs?.isEmpty() == true -> EmptyState(
                icon = Icons.Rounded.LibraryMusic,
                title = "No music found",
                message = "Copy audio files to your phone and they will show up here.",
            )
            else -> {
                OutlinedTextField(
                    value = filter,
                    onValueChange = { filter = it },
                    placeholder = { Text("Search your music") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                )
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(onClick = { play(shown) }, shape = VShapes.Pill) { Text("Play all") }
                    OutlinedButton(onClick = { play(shown.shuffled()) }, shape = VShapes.Pill) { Text("Shuffle") }
                }
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 160.dp)) {
                    items(shown, key = { it.id }) { song ->
                        VideoRow(
                            item = song,
                            onClick = {
                                PlayQueue.items = shown
                                onOpenVideo(song.id)
                            },
                        )
                    }
                }
            }
        }
    }
}
