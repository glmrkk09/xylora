package com.xylora.app.ui.screens

import com.xylora.app.ui.components.sharedSearchBar
import com.xylora.app.AppLog
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.NorthWest
import androidx.compose.material.icons.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SearchOff
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.data.local.SearchHistoryEntity
import com.xylora.app.di.AppGraph
import com.xylora.app.domain.Channel
import com.xylora.app.domain.Playlist
import com.xylora.app.domain.SearchFilter
import com.xylora.app.domain.VideoItem
import com.xylora.app.domain.formatCount
import com.xylora.app.ui.components.CategoryChip
import com.xylora.app.ui.components.ChannelAvatar
import com.xylora.app.ui.components.EmptyState
import com.xylora.app.ui.components.LoadingRow
import com.xylora.app.ui.components.Thumbnail
import com.xylora.app.ui.components.VideoCard
import androidx.compose.material3.TextButton
import com.xylora.app.ui.theme.LocalXyloraAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun SearchScreen(
    graph: AppGraph,
    initialQuery: String,
    onBack: () -> Unit,
    onOpenVideo: (String) -> Unit,
    onOpenChannel: (String) -> Unit,
    onOpenPlaylist: (String) -> Unit,
    showBack: Boolean = true
) {
    val accent = LocalXyloraAccent.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current

    val focusRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    var query by rememberSaveable { mutableStateOf(initialQuery) }
    var submitted by rememberSaveable { mutableStateOf(initialQuery.trim()) }
    var filter by rememberSaveable { mutableStateOf(SearchFilter.VIDEOS) }
    var autoFocused by rememberSaveable { mutableStateOf(false) }
    var fieldFocused by remember { mutableStateOf(false) }

    val suggestions = remember { mutableStateListOf<String>() }
    val videos = remember { mutableStateListOf<VideoItem>() }
    val channels = remember { mutableStateListOf<Channel>() }
    val playlists = remember { mutableStateListOf<Playlist>() }
    var nextToken by remember { mutableStateOf<Any?>(null) }
    var loading by remember { mutableStateOf(submitted.isNotBlank()) }
    var loadingMore by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(submitted.isNotBlank()) }
    var error by remember { mutableStateOf<String?>(null) }

    val history by graph.db.searchHistoryDao().observeRecent().collectAsStateWithLifecycle(initialValue = emptyList<SearchHistoryEntity>())
    val listState = rememberLazyListState()

    LaunchedEffect(Unit) {
        if (!autoFocused && submitted.isBlank()) {
            withFrameNanos { }
            focusRequester.requestFocus()
            keyboard?.show()
        }
        autoFocused = true
    }

    LaunchedEffect(initialQuery) {
        if (initialQuery.isNotBlank() && initialQuery.trim() != submitted) {
            query = initialQuery
            submitted = initialQuery.trim()
        }
    }

    // Debounced suggestions while the user types.
    LaunchedEffect(query, submitted, fieldFocused) {
        if (!fieldFocused || query.isBlank() || query.trim() == submitted) {
            suggestions.clear()
            return@LaunchedEffect
        }
        delay(220)
        val result = runCatching { graph.repo.suggestions(query.trim()) }.getOrDefault(emptyList())
        suggestions.clear()
        suggestions.addAll(result.take(8))
    }

    suspend fun runSearch(reset: Boolean) {
        val q = submitted.trim()
        if (q.isBlank()) return
        if (reset) {
            loading = true
            error = null
            videos.clear(); channels.clear(); playlists.clear(); nextToken = null
        } else {
            if (loadingMore || nextToken == null) return
            loadingMore = true
        }
        var token = if (reset) null else nextToken
        // A page can hold only repeats or filtered items, so keep going until something new arrives.
        for (attempt in 1..4) {
            val page = runCatching { graph.repo.searchPage(q, filter, token) }
                .onFailure { AppLog.error("Search", "Search failed", it) }
                .getOrNull()
            if (page == null) {
                if (reset && attempt == 1) error = "Search failed. Check your connection and try again."
                break
            }
            val newVideos = page.videos.filter { v -> !v.isShort && videos.none { it.id == v.id } }
            val newChannels = page.channels.filter { c -> channels.none { it.id == c.id } }
            val newPlaylists = page.playlists.filter { p -> playlists.none { it.id == p.id } }
            videos.addAll(newVideos.distinctBy { it.id })
            channels.addAll(newChannels)
            playlists.addAll(newPlaylists)
            token = page.next
            nextToken = token
            if (token == null || newVideos.isNotEmpty() || newChannels.isNotEmpty() || newPlaylists.isNotEmpty()) break
        }
        loading = false
        loadingMore = false
    }

    fun submit(text: String) {
        val q = text.trim()
        if (q.isBlank()) return
        query = q
        submitted = q
        fieldFocused = false
        suggestions.clear()
        focusManager.clearFocus()
        keyboard?.hide()
        scope.launch {
            runCatching { graph.repo.recordSearch(q) }
            listState.requestScrollToItem(0)
            runSearch(true)
        }
    }

    LaunchedEffect(submitted, filter, initialQuery) {
        if (submitted.isBlank() && initialQuery.isNotBlank()) {
            submitted = initialQuery.trim()
        }
        if (submitted.isNotBlank()) {
            searched = true
            runSearch(true)
        }
    }

    LaunchedEffect(listState, submitted, filter) {
        snapshotFlow {
            val total = listState.layoutInfo.totalItemsCount
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            // Include the count, so a list that is still near its end asks again after growing.
            (total > 0 && last >= total - 4) to total
        }.distinctUntilChanged().collect { (near, _) ->
            if (near && nextToken != null) runSearch(false)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
            .imePadding()
    ) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 20.dp, top = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Search", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold,
                color = VPalette.TextPrimary, modifier = Modifier.weight(1f))
            IpStatusChip(graph)
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = if (showBack) 4.dp else 20.dp, end = 20.dp, top = 12.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (showBack) {
                IconButton(onClick = {
                    keyboard?.hide()
                    onBack()
                }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back", tint = VPalette.TextPrimary)
                }
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .sharedSearchBar()
                    .clip(RoundedCornerShape(18.dp))
                    .background(VPalette.SurfaceElevated)
                    .border(1.dp, if (fieldFocused) accent.primary else VPalette.Outline, RoundedCornerShape(18.dp))
                    .padding(horizontal = 16.dp, vertical = 15.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Rounded.Search, contentDescription = null, tint = VPalette.TextTertiary, modifier = Modifier.size(19.dp))
                Spacer(Modifier.width(10.dp))
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text("Songs, artists, albums", style = MaterialTheme.typography.bodyLarge, color = VPalette.TextTertiary)
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { value ->
                            query = value.take(160)
                            if (value.isEmpty()) {
                                submitted = ""
                                searched = false
                                videos.clear(); channels.clear(); playlists.clear(); nextToken = null
                            }
                        },
                        singleLine = true,
                        textStyle = TextStyle(color = VPalette.TextPrimary, fontSize = 15.sp),
                        cursorBrush = SolidColor(accent.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit(query) }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focusRequester)
                            .onFocusChanged { fieldFocused = it.isFocused }
                    )
                }
                if (query.isNotEmpty()) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Clear",
                        tint = VPalette.TextSecondary,
                        modifier = Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .clickable {
                                query = ""
                                submitted = ""
                                searched = false
                                videos.clear(); channels.clear(); playlists.clear(); nextToken = null
                                focusRequester.requestFocus()
                                keyboard?.show()
                            }
                    )
                }
            }
            if (query.isNotBlank() && fieldFocused) {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = "Search",
                    color = accent.primary,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(VShapes.Pill)
                        .clickable { submit(query) }
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                )
            }
        }

        if (fieldFocused && suggestions.isNotEmpty()) {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                items(suggestions) { suggestion ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { submit(suggestion) }
                            .padding(horizontal = 20.dp, vertical = 13.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.Search, contentDescription = null, tint = VPalette.TextTertiary, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(14.dp))
                        Text(suggestion, style = MaterialTheme.typography.bodyLarge, color = VPalette.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            return@Column
        }

        if (fieldFocused && query.isBlank() && history.isNotEmpty()) {
            LazyColumn(modifier = Modifier.fillMaxSize()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Recent searches", style = MaterialTheme.typography.titleSmall, color = VPalette.TextSecondary, modifier = Modifier.weight(1f))
                        Text(
                            "Clear",
                            style = MaterialTheme.typography.labelMedium,
                            color = accent.primary,
                            modifier = Modifier.clip(VShapes.Pill).clickable {
                                scope.launch { graph.db.searchHistoryDao().clear() }
                            }.padding(6.dp)
                        )
                    }
                }
                items(history.take(5), key = { it.query }) { row ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { submit(row.query) }
                            .padding(horizontal = 20.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Rounded.History, contentDescription = null, tint = VPalette.TextTertiary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(14.dp))
                        Text(row.query, style = MaterialTheme.typography.bodyLarge, color = VPalette.TextPrimary, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Icon(
                            Icons.Rounded.NorthWest,
                            contentDescription = "Use search",
                            tint = VPalette.TextTertiary,
                            modifier = Modifier.size(18.dp).clickable { submit(row.query) }
                        )
                    }
                }
                item(key = "browse") { BrowseTiles(::submit) }
            }
            return@Column
        }

        if (!searched && submitted.isBlank()) {
            Column(Modifier.verticalScroll(rememberScrollState())) { BrowseTiles(::submit) }
            return@Column
        }

        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(listOf(SearchFilter.VIDEOS, SearchFilter.CHANNELS, SearchFilter.PLAYLISTS)) { f ->
                CategoryChip(label = f.label, selected = f == filter, onClick = {
                    if (f != filter) {
                        filter = f
                    }
                })
            }
        }

        when {
            loading -> LoadingRow("Searching for “$submitted”…")
            error != null && videos.isEmpty() && channels.isEmpty() && playlists.isEmpty() -> EmptyState(
                icon = Icons.Rounded.SearchOff,
                title = "No results",
                message = error ?: "Something went wrong.",
                actionLabel = "Retry",
                onAction = { scope.launch { runSearch(true) } }
            )
            videos.isEmpty() && channels.isEmpty() && playlists.isEmpty() -> EmptyState(
                icon = Icons.Rounded.SearchOff,
                title = "Nothing found",
                message = "No results for “$submitted”. Try different keywords or another filter.",
            )
            else -> LazyColumn(
                state = listState,
                contentPadding = PaddingValues(top = 4.dp, bottom = 28.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                if (!loading && isChannelsOnlyServer(filter)) {
                    // Channel tab returned through the generic parser fallback: synthesize rows from videos.
                }
                if (playlists.isNotEmpty()) {
                    item(key = "playlists-header") {
                        Text(
                            "Playlists",
                            style = MaterialTheme.typography.titleMedium,
                            color = VPalette.TextSecondary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                    items(playlists.distinctBy { it.id }, key = { "pl-${it.id}" }) { pl ->
                        PlaylistRow(pl, onClick = { onOpenPlaylist(pl.id) })
                    }
                }
                if (channels.isNotEmpty()) {
                    item(key = "channels-header") {
                        Text(
                            "Channels",
                            style = MaterialTheme.typography.titleMedium,
                            color = VPalette.TextSecondary,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                    items(channels.distinctBy { it.id }, key = { "ch-${it.id}" }) { ch ->
                        ChannelRow(ch, onClick = { onOpenChannel(ch.id) })
                    }
                }
                val songs = videos.filter { v -> !v.isShort }.distinctBy { it.id }
                songs.firstOrNull()?.let { top ->
                    item(key = "top-result") { TopResultCard(top) { onOpenVideo(top.id) } }
                }
                items(songs.drop(1), key = { "v-${it.id}" }) { item ->
                    SongRow(item) { onOpenVideo(item.id) }
                }
                if (loadingMore) {
                    item(key = "more") {
                        LoadingRow("Loading more…")
                    }
                } else if (nextToken != null) {
                    item(key = "load-more") {
                        TextButton(
                            onClick = { scope.launch { runSearch(false) } },
                            modifier = Modifier.fillMaxWidth()
                        ) { Text("Load more") }
                    }
                }
            }
        }
    }
}

private fun isChannelsOnlyServer(filter: SearchFilter): Boolean = filter == SearchFilter.CHANNELS
private fun filterVideos(filter: SearchFilter, item: VideoItem): Boolean = true

@Composable
private fun ChannelRow(channel: Channel, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        ChannelAvatar(channel.avatarUrl, channel.name, size = 56.dp)
        Spacer(Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(channel.name, style = MaterialTheme.typography.titleMedium, color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = listOfNotNull(
                channel.subscriberCount.takeIf { it > 0 }?.let { "${formatCount(it)} subscribers" },
                channel.videoCount.takeIf { it > 0 }?.let { "${formatCount(it)} tracks" }
            ).joinToString(" • ")
            if (meta.isNotBlank()) {
                Text(meta, style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary, maxLines = 1)
            }
            if (channel.description.isNotBlank()) {
                Text(channel.description, style = MaterialTheme.typography.bodySmall, color = VPalette.TextTertiary, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun PlaylistRow(playlist: Playlist, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(modifier = Modifier.width(140.dp).height(80.dp)) {
            Thumbnail(playlist.thumbnailUrl, Modifier.fillMaxSize(), playlist.title, cornerRadius = 10.dp)
            Surface(
                color = VPalette.ScrimBottom,
                modifier = Modifier.align(Alignment.BottomEnd).padding(6.dp),
                shape = RoundedCornerShape(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp)) {
                    Icon(Icons.Rounded.PlaylistPlay, contentDescription = null, tint = androidx.compose.ui.graphics.Color.White, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("${playlist.videoCount}", style = MaterialTheme.typography.labelSmall, color = androidx.compose.ui.graphics.Color.White)
                }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(playlist.title, style = MaterialTheme.typography.titleSmall, color = VPalette.TextPrimary, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(3.dp))
            Text("Playlist • ${playlist.channelName}", style = MaterialTheme.typography.bodySmall, color = VPalette.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onClick) {
            Icon(Icons.Rounded.PlaylistPlay, contentDescription = null, tint = VPalette.TextTertiary)
        }
    }
}
