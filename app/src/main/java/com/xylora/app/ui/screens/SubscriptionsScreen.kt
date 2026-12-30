package com.xylora.app.ui.screens

import com.xylora.app.AppLog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.outlined.Subscriptions as SubscriptionsOutlined
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.data.local.SubscriptionEntity
import com.xylora.app.di.AppGraph
import com.xylora.app.domain.VideoItem
import com.xylora.app.domain.formatDuration
import com.xylora.app.ui.components.CategoryChip
import com.xylora.app.ui.components.ChannelAvatar
import com.xylora.app.ui.components.EmptyState
import com.xylora.app.ui.components.LoadingRow
import com.xylora.app.ui.components.ScreenHeader
import com.xylora.app.ui.components.VideoRow
import com.xylora.app.ui.theme.LocalXyloraAccent
import com.xylora.app.ui.theme.VPalette
import kotlinx.coroutines.launch

@Composable
fun SubscriptionsScreen(
    graph: AppGraph,
    onOpenVideo: (String) -> Unit,
    onOpenChannel: (String) -> Unit,
    onDiscover: () -> Unit
) {
    val accent = LocalXyloraAccent.current
    val scope = rememberCoroutineScope()
    val subs by graph.db.subscriptionDao().observeAll().collectAsStateWithLifecycle(initialValue = emptyList<SubscriptionEntity>())
    val videos = remember { mutableStateListOf<VideoItem>() }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var tab by remember { mutableStateOf("Latest") }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(subs.size, reload) {
        if (subs.isEmpty()) {
            videos.clear()
            return@LaunchedEffect
        }
        loading = true
        error = null
        val result = runCatching { graph.repo.subscriptionVideos(limitPerChannel = 8) }
            .onFailure { AppLog.error("Subscriptions", "Could not refresh feed", it) }
            .getOrNull()
        videos.clear()
        if (result != null) {
            videos.addAll(result.sortedByDescending { it.uploadedAt })
        } else {
            error = "Couldn't refresh your subscriptions feed. Check your connection."
        }
        loading = false
    }

    Column(modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        ScreenHeader(
            title = "Subscriptions",
            subtitle = if (subs.isEmpty()) "Follow artists you love" else "${subs.size} channels · ${videos.size} new tracks",
            actions = {
                IconButton(onClick = { reload++ }) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh feed", tint = VPalette.TextSecondary)
                }
            }
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CategoryChip(label = "Latest", selected = tab == "Latest", onClick = { tab = "Latest" })
            CategoryChip(label = "Channels (${subs.size})", selected = tab == "Channels", onClick = { tab = "Channels" })
        }

        if (subs.isEmpty()) {
            EmptyState(
                icon = Icons.Outlined.SubscriptionsOutlined,
                title = "No subscriptions yet",
                message = "Open any artist or channel and tap Subscribe. Your feed will collect the newest tracks from every channel you follow, right here.",
                actionLabel = "Discover channels",
                onAction = onDiscover
            )
            return@Column
        }

        if (tab == "Channels") {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(0.dp)
            ) {
                items(subs, key = { it.channelId }) { sub ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenChannel(sub.channelId) }
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ChannelAvatar(sub.avatarUrl, sub.name, size = 48.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(sub.name, style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (sub.subscriberCount > 0) {
                                Text("${com.xylora.app.domain.formatCount(sub.subscriberCount)} subscribers", style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary)
                            }
                            if (sub.description.isNotBlank()) {
                                Text(sub.description, style = MaterialTheme.typography.bodySmall, color = VPalette.TextTertiary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        IconButton(onClick = {
                            scope.launch {
                                graph.db.subscriptionDao().delete(sub.channelId)
                                graph.messages.emit("Unsubscribed from ${sub.name}")
                            }
                        }) {
                            Icon(Icons.Rounded.Subscriptions, contentDescription = "Unsubscribe", tint = accent.primary)
                        }
                    }
                }
            }
            return@Column
        }

        when {
            loading && videos.isEmpty() -> Column(modifier = Modifier.fillMaxSize()) {
                LoadingRow("Gathering tracks from ${subs.size} channels…")
            }
            error != null && videos.isEmpty() -> EmptyState(
                icon = Icons.Rounded.CloudOff,
                title = "Feed unavailable",
                message = error ?: "",
                actionLabel = "Retry",
                onAction = { reload++ }
            )
            videos.isEmpty() && !loading -> EmptyState(
                icon = Icons.Rounded.Subscriptions,
                title = "No new tracks",
                message = "Nothing new from your channels right now. Pull refresh or check back later.",
                actionLabel = "Refresh",
                onAction = { reload++ }
            )
            else -> LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp)
            ) {
                items(videos.distinctBy { it.id }, key = { it.id }) { item ->
                    VideoRow(
                        item = item,
                        onClick = { onOpenVideo(item.id) },
                        onClickChannel = { onOpenChannel(item.channelId) }
                    )
                }
                if (loading) item(key = "more") { LoadingRow("Refreshing…") }
            }
        }
    }
}
