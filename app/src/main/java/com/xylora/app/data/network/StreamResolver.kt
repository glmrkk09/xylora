package com.xylora.app.data.network

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import com.xylora.app.AppLog
import com.xylora.app.data.prefs.AppPreferences
import com.xylora.app.domain.Channel
import com.xylora.app.domain.PlaylistDetail
import com.xylora.app.domain.SearchFilter
import com.xylora.app.domain.StreamInfo
import com.xylora.app.domain.VideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** Wraps a source-specific page token so only the source that issued it consumes it. */
data class PageToken(val source: String, val token: Any?)

/**
 * Tries sources in priority order: InnerTubeX (1) → NewPipe (2) → RemoteClients (3) → Piped (4).
 * Stream lookups are shared between concurrent callers, cached briefly, and pinned to the IP
 * that minted them.
 * Never throws to the UI. On 3 consecutive total failures it asks WorkManager to refresh
 * clients.json within 30 minutes.
 */
class StreamResolver(
    private val local: StreamSource,
    private val remote: RemoteClientsSource,
    private val piped: PipedSource,
    private val prefs: AppPreferences,
    private val messages: MessageBus,
    private val onRepeatedFailure: () -> Unit,
    private val innertube: InnerTubeXSource,
    private val rotator: ProxyRotator,
    private val epoch: () -> Int
) {
    private data class Key(val videoId: String, val videoHeight: Int, val epoch: Int)
    private class Cached(val info: StreamInfo, val atMs: Long)

    private val recent = ConcurrentHashMap<Key, Cached>()
    private val inFlight = ConcurrentHashMap<Key, Deferred<StreamInfo?>>()
    private val unplayable = ConcurrentHashMap<String, Long>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val failureStreak = AtomicInteger(0)

    private val _activeSource = MutableStateFlow("InnerTubeX")
    val activeSource: StateFlow<String> = _activeSource

    private suspend fun orderedSources(forceFresh: Boolean = false): List<StreamSource> {
        val settings = prefs.current()
        if (settings.forcePipedOnly) return listOf(piped)
        return listOf(innertube, local, remote, piped).sortedBy { it.priority }
    }

    private suspend fun <T> attempt(what: String, block: suspend () -> T?): T? {
        return try {
            block()
        } catch (e: Throwable) {
            // Our own cancellation (the screen was left) must stop here, not count as a failure.
            currentCoroutineContext().ensureActive()
            AppLog.error("Sources", "$what failed", e)
            null
        }
    }

    private suspend fun recordSuccess(source: StreamSource) {
        _activeSource.value = source.name
        failureStreak.set(0)
    }

    private fun recordTotalFailure() {
        val count = failureStreak.incrementAndGet()
        if (count >= 3 && failureStreak.getAndSet(0) >= 3) {
            try {
                onRepeatedFailure()
            } catch (_: Throwable) {
            }
        }
    }

    private suspend fun <T> withFallback(
        what: String,
        streams: Boolean = false,
        block: suspend (StreamSource) -> T?
    ): T? {
        // InnerTubeX only resolves streams, so browsing starts at the next source.
        val sources = orderedSources().filter { streams || it !== innertube }
        // RemoteClients already coalesces, probes and gate-retries internally; a blanket
        // primary retry here would just storm YouTube a second time.
        sources.forEachIndexed { index, source ->
            if (index > 0) messages.emit("Switching source…")
            val result = attempt("${source.name} $what") { block(source) }
            if (result != null) {
                recordSuccess(source)
                return result
            }
        }
        AppLog.error("Sources", "Every source failed: $what")
        recordTotalFailure()
        return null
    }

    private suspend fun <T> withTokenFallback(what: String, token: Any?, block: suspend (StreamSource, Any?) -> T?): T? {
        val sources = orderedSources()
        val pageToken = token as? PageToken
        if (pageToken != null) {
            val owner = sources.firstOrNull { it.name == pageToken.source }
            if (owner != null) {
                val res = attempt("${owner.name} $what") { block(owner, pageToken.token) }
                if (res != null) {
                    recordSuccess(owner)
                    return res
                }
            }
        }
        // Fresh search fallback when no token or the token owner failed.
        val fresh = withFallback(what) { source -> block(source, null) }
        return fresh
    }

    suspend fun resolve(videoId: String, videoHeight: Int = 0): StreamInfo? {
        val key = Key(videoId, videoHeight, epoch())
        val now = System.currentTimeMillis()
        recent[key]?.takeIf { now - it.atMs < URL_TTL_MS }?.let { return it.info }
        // Already judged unplayable: retrying would only repeat the same requests.
        unplayable[videoId]?.let { if (now - it < UNPLAYABLE_TTL_MS) return null }

        inFlight[key]?.let { return it.await() }
        // Owned by the resolver, so one caller giving up doesn't cancel the others' lookup.
        val walk = scope.async(start = CoroutineStart.LAZY) { resolveUncached(key) }
        val running = inFlight.putIfAbsent(key, walk)
        if (running != null) {
            walk.cancel()
            return running.await()
        }
        walk.invokeOnCompletion { inFlight.remove(key, walk) }
        walk.start()
        return walk.await()
    }

    private suspend fun resolveUncached(key: Key): StreamInfo? {
        val info = withFallback("video ${key.videoId}", streams = true) { it.resolve(key.videoId, key.videoHeight) }
        if (info == null) {
            if (innertube.verdict(key.videoId) != null) {
                if (unplayable.size > 128) unplayable.clear()
                unplayable[key.videoId] = System.currentTimeMillis()
            }
            return null
        }
        pin(info)
        if (recent.size > 32) recent.clear()
        recent[key] = Cached(info, System.currentTimeMillis())
        return if (info.source.isBlank()) info.copy(source = _activeSource.value) else info
    }

    private fun pin(info: StreamInfo) {
        val proxy = rotator.activeSpec()
        info.audioStreams.forEach { StreamRoutes.pin(it.url, proxy, info.headers + it.headers) }
        (info.videoStreams + info.muxedStreams).forEach { StreamRoutes.pin(it.url, proxy, info.headers + it.headers) }
    }

    /** A playing link was refused: forget it and bench the client that made it. */
    fun onRefused(info: StreamInfo) {
        recent.keys.removeAll { it.videoId == info.videoId }
        (info.audioStreams.map { it.url } + info.videoStreams.map { it.url }).forEach(innertube::onRefused)
    }

    /**
     * New links for a video whose old ones stopped working. Each [turn] starts at the next
     * source (InnerTubeX again, then NewPipe, RemoteClients, Piped) and takes the first result
     * that [accept] allows.
     */
    suspend fun resolveFresh(videoId: String, turn: Int, videoHeight: Int = 0, accept: (StreamInfo) -> Boolean): StreamInfo? {
        recent.keys.removeAll { it.videoId == videoId }
        val sources = orderedSources()
        for (offset in sources.indices) {
            val source = sources[(turn + offset) % sources.size]
            val info = attempt("${source.name} new link for $videoId") { source.resolve(videoId, videoHeight) }
            if (info != null && accept(info)) {
                pin(info)
                recordSuccess(source)
                return if (info.source.isBlank()) info.copy(source = source.name) else info
            }
        }
        return null
    }

    suspend fun searchPage(query: String, filter: SearchFilter, token: Any?): SourcePage? {
        val page = withTokenFallback("search '$query'", token) { source, next -> source.searchPage(query, filter, next) } ?: return null
        val sourceName = _activeSource.value
        return page.copy(next = page.next?.let { PageToken(sourceName, it) })
    }

    suspend fun suggestions(query: String): List<String> {
        if (query.isBlank()) return emptyList()
        val sources = orderedSources()
        for (source in sources) {
            val res = attempt("${source.name} suggestions") { source.suggestions(query) }
            if (!res.isNullOrEmpty()) return res
        }
        return emptyList()
    }

    suspend fun channel(channelId: String): Channel? = withFallback("channel $channelId") { it.channel(channelId) }

    suspend fun channelVideos(channelId: String, tab: String, token: Any?): SourcePage? {
        val page = withTokenFallback("channel videos $channelId", token) { source, next -> source.channelVideos(channelId, tab, next) } ?: return null
        return page.copy(next = page.next?.let { PageToken(_activeSource.value, it) })
    }

    suspend fun playlist(playlistId: String, token: Any?): PlaylistDetail? {
        val page = withTokenFallback("playlist $playlistId", token) { source, next -> source.playlist(playlistId, next) } ?: return null
        return page.copy(next = page.next?.let { PageToken(_activeSource.value, it) })
    }

    suspend fun trending(): SourcePage? {
        val page = withFallback("trending") { it.trending() } ?: return null
        return page.copy(next = page.next?.let { PageToken(_activeSource.value, it) })
    }

    /** Weighted home feed: trending first, then category-driven searches. */
    suspend fun feedPage(query: String?, token: Any?): SourcePage? = withContext(Dispatchers.IO) {
        if (query.isNullOrBlank()) {
            val trend = trending()
            if (trend != null && trend.videos.isNotEmpty()) return@withContext trend
        }
        searchPage(query ?: "trending", SearchFilter.VIDEOS, token)
    }

    private companion object {
        const val URL_TTL_MS = 20L * 60 * 1000
        const val UNPLAYABLE_TTL_MS = 10L * 60 * 1000
    }
}
