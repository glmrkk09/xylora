package com.xylora.app.data.repo

import com.xylora.app.AppLog
import com.xylora.app.data.local.AppDatabase
import com.xylora.app.data.local.LIKED_ID
import com.xylora.app.data.local.SearchHistoryEntity
import com.xylora.app.data.local.SubscriptionEntity
import com.xylora.app.data.local.WatchProgressEntity
import com.xylora.app.data.network.MessageBus
import com.xylora.app.data.network.StreamResolver
import com.xylora.app.data.prefs.AppPreferences
import com.xylora.app.domain.Channel
import com.xylora.app.domain.PlaylistDetail
import com.xylora.app.domain.SearchFilter
import com.xylora.app.domain.StreamInfo
import com.xylora.app.domain.VideoItem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.async

class VideoRepository(
    private val resolver: StreamResolver,
    private val catalog: com.xylora.app.data.network.MusicCatalog,
    private val db: AppDatabase,
    private val prefs: AppPreferences,
    private val messages: MessageBus
) {
    private val metaCache = ConcurrentHashMap<String, VideoItem>()

    fun remember(item: VideoItem) {
        if (item.id.isNotBlank()) metaCache[item.id] = item
    }

    fun rememberAll(items: List<VideoItem>) {
        items.forEach { remember(it) }
    }

    fun cached(id: String): VideoItem? = metaCache[id]

    private class Early(val atMs: Long, val job: kotlinx.coroutines.Deferred<StreamInfo?>) {
        fun fresh() = System.currentTimeMillis() - atMs < 15 * 60_000L
    }

    private val early = ConcurrentHashMap<String, Early>()
    private val earlyScope = kotlinx.coroutines.CoroutineScope(
        kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.IO
    )

    /** Looks up links before they are needed. [resolve] takes the result once, even mid-lookup. */
    fun prefetch(videoId: String): kotlinx.coroutines.Deferred<StreamInfo?> {
        early[videoId]?.takeIf { it.fresh() }?.let { return it.job }
        early.values.removeAll { !it.fresh() }
        val job = earlyScope.async { runCatching { resolver.resolve(videoId) }.getOrNull() }
        early[videoId] = Early(System.currentTimeMillis(), job)
        return job
    }

    suspend fun resolve(videoId: String): StreamInfo? = coroutineScope {
        // What plays next comes from YouTube Music's radio, never from video suggestions.
        val knownArtist = cached(videoId)?.channelName.orEmpty()
        val party = com.xylora.app.party.PartyClient.state.value
        val listening = party.inParty && party.you?.isHost != true
        val sameArtist = async { if (listening) emptyList() else artistSongs(knownArtist) }
        val radio = async { catalog.radio(videoId) }
        val taste = taste()
        val info = early.remove(videoId)?.takeIf { it.fresh() }?.job?.await()
            ?: resolver.resolve(videoId)
        if (info == null) {
            radio.cancel()
            sameArtist.cancel()
            return@coroutineScope null
        }
        val fromRadio = radio.await()
        // A source without page details must not blank what the lists already know.
        val known = cached(videoId)
        val filled = info.copy(
            title = info.title.ifBlank { known?.title.orEmpty() },
            channelId = info.channelId.ifBlank { known?.channelId.orEmpty() },
            channelName = info.channelName.ifBlank { known?.channelName.orEmpty() },
            durationSec = info.durationSec.takeIf { it > 0 } ?: known?.durationSec ?: 0
        )
        val current = VideoItem(id = videoId, title = filled.title, channelName = filled.channelName)
        val byArtist = sameArtist.await().ifEmpty {
            if (!listening && knownArtist.isBlank()) artistSongs(filled.channelName) else emptyList()
        }
        // A song we didn't suggest was picked by the listener, so it starts a new session.
        val mix = session?.takeIf { videoId == it.seed.id || videoId in it.offered }
            ?: Session(current, fromRadio).also { session = it }
        val next = taste.rank(current, fromRadio, byArtist, mix.seed, mix.radio)
        mix.offered.addAll(next.map { it.id })
        rememberAll(next)
        remember(
            VideoItem(
                id = videoId,
                title = filled.title,
                channelId = filled.channelId,
                channelName = filled.channelName,
                thumbnailUrl = filled.thumbnailUrl,
                durationSec = filled.durationSec,
                views = filled.views,
                uploadedAt = filled.uploadDate,
                isLive = filled.isLive
            )
        )
        filled.copy(related = next)
    }

    private class Session(val seed: VideoItem, val radio: List<VideoItem>) {
        val offered: MutableSet<String> = ConcurrentHashMap.newKeySet()
    }

    @Volatile
    private var session: Session? = null

    private val radios = ConcurrentHashMap<String, Pair<Long, List<VideoItem>>>()

    /** Songs close to the ones you play most, taken in turns from each radio. */
    private suspend fun favouriteRadios(taste: Taste): List<VideoItem> = coroutineScope {
        val lists = taste.favouriteSongs(2).map { seed ->
            async {
                radios[seed]?.takeIf { System.currentTimeMillis() - it.first < RADIO_MS }?.second
                    ?: catalog.radio(seed).take(15).also {
                        if (it.isNotEmpty()) radios[seed] = System.currentTimeMillis() to it
                    }
            }
        }.awaitAll()
        (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }
            .distinctBy { it.id }
    }

    private suspend fun artistSongs(artist: String): List<VideoItem> {
        val name = Taste.credits(artist).firstOrNull() ?: return emptyList()
        return runCatching { catalog.search(name, SearchFilter.VIDEOS, null)?.videos }.getOrNull().orEmpty()
    }

    private suspend fun taste(): Taste {
        val lengths = db.watchProgressDao().observeAll().first().associate { it.videoId to it.durationMs }
        val plays = db.listenDao().recent(TASTE_HISTORY).map {
            Play(it.videoId, it.artist, it.startedAt, it.listenedMs, lengths[it.videoId] ?: 0L)
        }
        val library = db.libraryDao()
        val liked = library.getPlaylistVideos(LIKED_ID)
        val saved = library.observePlaylists().first().filter { it.id != LIKED_ID }
            .flatMap { library.getPlaylistVideos(it.id) }.map { it.channelName } +
            library.getWatchLater().map { it.channelName }
        return Taste(
            plays, liked.map { it.channelName }, System.currentTimeMillis(),
            liked.map { it.videoId }, saved,
        )
    }

    /** Stream info that includes video, for downloads. Playback only asks for audio. */
    suspend fun resolveForDownload(videoId: String, height: Int): StreamInfo? =
        resolver.resolve(videoId, height)

    suspend fun searchPage(query: String, filter: SearchFilter, token: Any?): com.xylora.app.data.network.SourcePage? {
        val page = catalog.search(query, filter, token) ?: return null
        rememberAll(page.videos)
        return page
    }

    private data class FeedRequest(val query: String, val weight: Int, val token: Any? = null)

    private data class MixToken(val requests: List<FeedRequest>)

    suspend fun feedPage(category: String, token: Any?): com.xylora.app.data.network.SourcePage? {
        val q = categoryQuery(category)
        val personal = category == "All" || category == "For You"
        val requests = (token as? MixToken)?.requests
            ?: if (personal && token == null) personalRequests() else emptyList()
        val page = if (requests.isNotEmpty()) {
            mixedPage(requests, SearchFilter.VIDEOS)
        } else {
            catalog.search(q, SearchFilter.VIDEOS, token)
        } ?: return null
        // Signed in: the account's own YouTube Music picks lead the personal feed.
        val mine = if (personal && token == null) accountPicks?.invoke().orEmpty() else emptyList()
        // New-to-you songs from your favourites' radios, alternated with the searches.
        val close = if (personal && token == null) {
            val taste = taste()
            favouriteRadios(taste).filter { taste.fresh(it.id) }
        } else emptyList()
        val blended = (0 until maxOf(close.size, page.videos.size))
            .flatMap { listOfNotNull(close.getOrNull(it), page.videos.getOrNull(it)) }
        val result = page.copy(videos = (mine + blended).distinctBy { it.id })
        rememberAll(result.videos)
        return result
    }

    var accountPicks: (suspend () -> List<VideoItem>)? = null

    suspend fun feedSearches(): List<String> = db.searchHistoryDao().recentQueries(FEED_SEARCH_LIMIT)

    private suspend fun mixedPage(requests: List<FeedRequest>, filter: SearchFilter): com.xylora.app.data.network.SourcePage? = coroutineScope {
        val results = requests.map { request ->
            async { request to catalog.search(request.query, filter, request.token) }
        }.awaitAll()
        if (results.all { it.second == null }) return@coroutineScope null
        val queues = results.map { (request, page) -> request.weight to ArrayDeque(page?.videos.orEmpty()) }
        val mixed = mutableListOf<VideoItem>()
        while (queues.any { it.second.isNotEmpty() }) {
            queues.forEach { (weight, queue) ->
                repeat(weight) { queue.removeFirstOrNull()?.let { mixed.add(it) } }
            }
        }
        val more = results.mapNotNull { (request, page) -> page?.next?.let { request.copy(token = it) } }
        com.xylora.app.data.network.SourcePage(
            videos = mixed.distinctBy { it.id },
            next = if (more.isEmpty()) null else MixToken(more)
        )
    }

    private suspend fun personalRequests(): List<FeedRequest> {
        val taste = taste()
        val artists = taste.topArtists(3)
        val searches = feedSearches().take(2)
        if (artists.isEmpty() && searches.isEmpty()) return emptyList()
        val favourites = artists.mapIndexed { index, artist -> FeedRequest(artist, if (index == 0) 3 else 2) }
        val discovery = listOf("For You", "Pop", "Hip-Hop", "Electronic").random()
        // A random genre only while there is no favourite song to branch out from.
        val random = if (taste.favouriteSongs(1).isEmpty()) listOf(FeedRequest(categoryQuery(discovery), 1)) else emptyList()
        return favourites + searches.map { FeedRequest(it, 1) } + random
    }

    suspend fun suggestions(query: String): List<String> = resolver.suggestions(query)

    suspend fun channel(channelId: String): Channel? = resolver.channel(channelId)

    suspend fun channelVideos(channelId: String, tab: String, token: Any?): com.xylora.app.data.network.SourcePage? {
        val page = resolver.channelVideos(channelId, tab, token) ?: return null
        rememberAll(page.videos)
        return page
    }

    suspend fun playlist(playlistId: String, token: Any? = null): PlaylistDetail? {
        val detail = resolver.playlist(playlistId, token) ?: return null
        rememberAll(detail.videos)
        return detail
    }

    suspend fun saveProgress(videoId: String, positionMs: Long, durationMs: Long) {
        val cached = metaCache[videoId]
        db.watchProgressDao().upsert(
            WatchProgressEntity(
                videoId = videoId,
                title = cached?.title.orEmpty(),
                channelName = cached?.channelName.orEmpty(),
                thumbnailUrl = cached?.thumbnailUrl.orEmpty(),
                positionMs = positionMs.coerceAtLeast(0L),
                durationMs = durationMs.coerceAtLeast(0L),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun progress(videoId: String): WatchProgressEntity? = db.watchProgressDao().get(videoId)

    suspend fun markCompleted(videoId: String, durationMs: Long) {
        saveProgress(videoId, durationMs, durationMs)
    }

    suspend fun recordSearch(query: String) {
        val q = query.trim()
        if (q.isBlank()) return
        db.searchHistoryDao().upsert(SearchHistoryEntity(q, System.currentTimeMillis()))
    }

    suspend fun toggleSubscription(channel: Channel): Boolean {
        val dao = db.subscriptionDao()
        val existing = dao.get(channel.id)
        return if (existing != null) {
            dao.delete(channel.id)
            false
        } else {
            dao.upsert(
                SubscriptionEntity(
                    channelId = channel.id,
                    name = channel.name,
                    avatarUrl = channel.avatarUrl,
                    addedAt = System.currentTimeMillis(),
                    description = channel.description,
                    subscriberCount = channel.subscriberCount
                )
            )
            true
        }
    }

    suspend fun subscribe(channel: Channel) {
        if (channel.id.isBlank()) return
        db.subscriptionDao().upsert(
            SubscriptionEntity(
                channelId = channel.id,
                name = channel.name,
                avatarUrl = channel.avatarUrl,
                addedAt = System.currentTimeMillis(),
                description = channel.description,
                subscriberCount = channel.subscriberCount
            )
        )
    }

    /** Aggregated local subscription feed: newest videos from every subscribed channel. */
    suspend fun subscriptionVideos(limitPerChannel: Int = 8): List<VideoItem> = coroutineScope {
        val subs = db.subscriptionDao().getAll()
        if (subs.isEmpty()) return@coroutineScope emptyList()
        val semaphore = Semaphore(4)
        val lists = subs.map { sub ->
            async {
                semaphore.withPermit {
                    val page = try {
                        resolver.channelVideos(sub.channelId, "videos", null)
                    } catch (e: Throwable) {
                        AppLog.error("Subscriptions", "Could not load ${sub.name}", e)
                        null
                    }
                    page?.videos.orEmpty().filter { !it.isShort }.take(limitPerChannel).map { v ->
                        if (v.channelId.isBlank()) v.copy(channelId = sub.channelId, channelName = sub.name) else v
                    }
                }
            }
        }.awaitAll()
        val all = lists.flatten()
        rememberAll(all)
        all.distinctBy { it.id }
    }

    /** Display label for the active resolution layer. */
    fun activeSourceLabel(): String = resolver.activeSource.value

    suspend fun forceRefreshClients(): Boolean = clientsRefresh()

    private var clientsRefresh: suspend () -> Boolean = { false }

    fun attachClientsRefresh(block: suspend () -> Boolean) {
        clientsRefresh = block
    }

    companion object {
        private const val FEED_SEARCH_LIMIT = 4
        private const val TASTE_HISTORY = 500
        private const val RADIO_MS = 30 * 60_000L

        /** Music-only discovery chips shown on Home. */
        val CATEGORIES = listOf(
            "For You", "Pop", "Hip-Hop", "Rock", "Electronic", "R&B", "Jazz",
            "Classical", "Lo-Fi", "Indie", "K-Pop", "Latin", "Metal", "Country", "Bollywood"
        )

        fun categoryQuery(category: String): String = when (category) {
            "All" -> "top songs"
            "For You" -> "popular songs"
            "Pop" -> "pop hits"
            "Hip-Hop" -> "hip hop hits"
            "Rock" -> "rock hits"
            "Electronic" -> "electronic dance hits"
            "R&B" -> "r&b hits"
            "Jazz" -> "jazz"
            "Classical" -> "classical"
            "Lo-Fi" -> "lofi beats"
            "Indie" -> "indie hits"
            "K-Pop" -> "kpop hits"
            "Latin" -> "latin hits"
            "Metal" -> "metal hits"
            "Country" -> "country hits"
            "Bollywood" -> "bollywood hits"
            else -> "$category music"
        }
    }
}
