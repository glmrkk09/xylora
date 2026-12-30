package com.xylora.app.ui.screens

import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import com.xylora.app.ui.components.GreetingHeader
import com.xylora.app.AppLog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.data.prefs.AppSettings
import com.xylora.app.di.AppGraph
import com.xylora.app.domain.VideoItem
import com.xylora.app.ui.components.CategoryChip
import com.xylora.app.ui.components.EmptyState
import com.xylora.app.ui.components.SkeletonFeed
import com.xylora.app.ui.components.UpdateBanner
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import com.xylora.app.ui.components.XyloraLogo
import com.xylora.app.ui.theme.LocalXyloraAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import com.xylora.app.ui.theme.glass
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** The feed as last loaded. Kept while the app is running, so coming back to Home doesn't fetch again. */
private object HomeFeed {
    var category = "All"
    val pages = mutableMapOf<String, Pair<List<VideoItem>, Any?>>()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    graph: AppGraph,
    onOpenVideo: (String) -> Unit,
    onOpenSearch: (String) -> Unit,
    onOpenChannel: (String) -> Unit,
    onOpenSettings: () -> Unit
) {
    val settings by graph.prefs.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val scope = rememberCoroutineScope()

    val categories = remember(settings.hideCategories) {
        val hidden = settings.hideCategories.split(",").map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
        listOf("All") + AppGraphCategories.categories.filter { it.lowercase() !in hidden }
    }
    var selectedCategory by remember { mutableStateOf(HomeFeed.category) }
    LaunchedEffect(categories) {
        if (selectedCategory !in categories) selectedCategory = "All"
    }

    // Filled from the cache right away, so the scroll position survives too.
    val cached = remember { HomeFeed.pages[HomeFeed.category] }
    val videos = remember { mutableStateListOf<VideoItem>().apply { cached?.let { addAll(it.first) } } }
    var nextToken by remember { mutableStateOf(cached?.second) }
    var loading by remember { mutableStateOf(cached == null) }
    var loadingMore by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()

    suspend fun loadFirst() {
        loading = true
        error = null
        val page = runCatching { graph.repo.feedPage(selectedCategory, null) }
            .onFailure { AppLog.error("Home", "Feed failed for $selectedCategory", it) }
            .getOrNull()
        coroutineContext.ensureActive()
        if (page == null || page.videos.isEmpty()) {
            AppLog.error("Home", "No tracks came back for $selectedCategory")
        }
        videos.clear()
        if (page != null) {
            val filtered = page.videos.filter { v ->
                !v.isShort
            }
            videos.addAll(filtered)
            nextToken = page.next
            // Must not suspend: the list isn't on screen until there are videos in it.
            listState.requestScrollToItem(0)
            if (filtered.isNotEmpty()) HomeFeed.pages[selectedCategory] = filtered to page.next
        } else {
            nextToken = null
            error = "Couldn't load your feed. Check your connection and try again."
        }
        loading = false
        refreshing = false
    }

    suspend fun loadMore() {
        if (loadingMore || loading || nextToken == null) return
        loadingMore = true
        val category = selectedCategory
        val page = runCatching { graph.repo.feedPage(selectedCategory, nextToken) }
            .onFailure { AppLog.error("Home", "Loading more failed", it) }
            .getOrNull()
        if (page != null) {
            val fresh = page.videos.filter { v -> !v.isShort && videos.none { it.id == v.id } }
            videos.addAll(fresh)
            nextToken = page.next
            HomeFeed.pages[category] = videos.toList() to page.next
        }
        loadingMore = false
    }

    // Songs already listened to, newest first.
    val history by remember { graph.db.watchProgressDao().observeAll() }
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val recent = remember(history) {
        history.filter { it.title.isNotBlank() }.distinctBy { it.videoId }.take(12)
            .map { VideoItem(id = it.videoId, title = it.title, channelName = it.channelName, thumbnailUrl = it.thumbnailUrl) }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val player = remember { com.xylora.app.playback.ExoBuilder.player(context) }
    var playing by remember { mutableStateOf(player.isPlaying) }
    LaunchedEffect(player) {
        while (true) {
            playing = player.isPlaying
            kotlinx.coroutines.delay(400L)
        }
    }
    val now = NowState(com.xylora.app.ui.components.MiniPlayerState.videoId, playing)

    // Loads once per category. After that only a pull to refresh (or Retry) fetches again.
    LaunchedEffect(selectedCategory, reloadKey) {
        HomeFeed.category = selectedCategory
        val saved = HomeFeed.pages[selectedCategory]
        if (saved == null) {
            loadFirst()
        } else {
            if (videos.toList() != saved.first) {
                videos.clear()
                videos.addAll(saved.first)
                listState.requestScrollToItem(0)
            }
            nextToken = saved.second
            error = null
            loading = false
            refreshing = false
        }
    }

    LaunchedEffect(listState, selectedCategory) {
        snapshotFlow {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 3
        }.distinctUntilChanged().collect { nearEnd ->
            if (nearEnd && nextToken != null) loadMore()
        }
    }

    // The logo row floats over the feed and fades out below, so there is no solid band cutting it off.
    val background = MaterialTheme.colorScheme.background
    val headerHeight = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 60.dp
    val refreshState = rememberPullToRefreshState()
    Box(modifier = Modifier.fillMaxSize().background(background)) {
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { refreshing = true; HomeFeed.pages.remove(selectedCategory); reloadKey++ },
            state = refreshState,
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = refreshState,
                    isRefreshing = refreshing,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = headerHeight),
                )
            },
            modifier = Modifier.fillMaxSize()
        ) {
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(top = headerHeight, bottom = 24.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            item(key = "greeting") {
                Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
                    // "You" is the placeholder until a name is set.
                    val name = settings.profileName.trim().takeUnless { it.isEmpty() || it == "You" }
                    GreetingHeader(name, Modifier.padding(top = 8.dp, bottom = 14.dp))
                    SearchPill { onOpenSearch("") }
                }
            }

            item(key = "update-banner") { UpdateBanner(onOpenSettings = onOpenSettings) }

            item(key = "categories") {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(categories) { cat ->
                        CategoryChip(label = cat, selected = cat == selectedCategory, onClick = {
                            if (cat != selectedCategory) selectedCategory = cat
                        })
                    }
                }
            }

            when {
                loading && videos.isEmpty() -> item(key = "skeleton") { SkeletonFeed(count = 4) }
                error != null && videos.isEmpty() -> item(key = "error") {
                    EmptyState(
                        icon = Icons.Rounded.CloudOff,
                        title = "Offline",
                        message = error ?: "",
                        actionLabel = "Retry",
                        onAction = { reloadKey++ }
                    )
                }
                videos.isEmpty() -> item(key = "empty") {
                    EmptyState(
                        icon = Icons.Rounded.Search,
                        title = "Nothing here yet",
                        message = "No songs found for $selectedCategory. Try another category.\n${com.xylora.app.data.network.LastError.message}",
                        actionLabel = "Refresh",
                        onAction = { reloadKey++ }
                    )
                }
                else -> {
                    val songs = videos.distinctBy { it.id }
                    val art = settings.showThumbnails != "never"
                    val picks = songs.drop(1).take(12)
                    val shelf = songs.drop(13).take(10)
                    val rest = songs.drop(23)

                    item(key = "featured") {
                        FeaturedSong(songs.first(), now, art) { onOpenVideo(songs.first().id) }
                    }
                    if (selectedCategory == "All" && recent.isNotEmpty()) {
                        item(key = "recent") {
                            SectionHeading("Jump back in")
                            CoverShelf(recent, now, art, onOpenVideo)
                        }
                    }
                    if (picks.isNotEmpty()) {
                        item(key = "picks") {
                            SectionHeading("Quick picks")
                            QuickPicks(picks, now, art, onOpenVideo)
                        }
                    }
                    if (shelf.isNotEmpty()) {
                        item(key = "shelf") {
                            SectionHeading(if (selectedCategory == "All") "Top songs" else "$selectedCategory hits")
                            CoverShelf(shelf, now, art, onOpenVideo)
                        }
                    }
                    if (rest.isNotEmpty()) {
                        item(key = "more-heading") { SectionHeading("More to play") }
                        items(rest, key = { "row-" + it.id }) { item ->
                            SongRow(item, now, art) { onOpenVideo(item.id) }
                        }
                    }
                    if (loadingMore) {
                        item(key = "loading-more") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                horizontalArrangement = Arrangement.Center
                            ) {
                                Text("Loading more…", style = MaterialTheme.typography.bodySmall, color = VPalette.TextTertiary)
                            }
                        }
                    }
                }
            }
        }
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(listOf(background.copy(alpha = 0.92f), background.copy(alpha = 0.6f), Color.Transparent)))
                .statusBarsPadding()
                .padding(horizontal = 20.dp, vertical = 10.dp)
        ) {
            XyloraLogo(size = 30.dp)
            Spacer(Modifier.weight(1f))
            IpStatusChip(graph)
        }
    }
}

object AppGraphCategories {
    val categories = com.xylora.app.data.repo.VideoRepository.CATEGORIES
}
