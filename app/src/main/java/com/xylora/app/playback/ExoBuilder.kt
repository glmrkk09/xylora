package com.xylora.app.playback

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheWriter
import com.xylora.app.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import kotlinx.coroutines.launch
import androidx.media3.datasource.cronet.CronetDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.dash.DashMediaSource
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.xylora.app.data.network.ClientEntry
import com.xylora.app.data.network.CronetClient
import com.xylora.app.data.network.DefaultClients
import com.xylora.app.domain.StreamInfo
import com.xylora.app.domain.SubtitleTrack
import com.xylora.app.domain.VideoStream
import java.io.File
import java.util.concurrent.Executors

@OptIn(UnstableApi::class)
object ExoBuilder {

    private const val CACHE_BYTES = 500L * 1024 * 1024

    @Volatile
    private var cacheInstance: SimpleCache? = null

    @Volatile
    private var playerInstance: ExoPlayer? = null

    private val httpExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "xylora-exo-http").apply { isDaemon = true }
    }

    fun simpleCache(context: Context): SimpleCache {
        cacheInstance?.let { return it }
        synchronized(this) {
            cacheInstance?.let { return it }
            val dir = File(context.cacheDir, "streams")
            val cache = SimpleCache(dir, LeastRecentlyUsedCacheEvictor(CACHE_BYTES), StandaloneDatabaseProvider(context.applicationContext))
            cacheInstance = cache
            return cache
        }
    }

    /** App-wide ExoPlayer used by the player screen and the MediaSessionService. */
    fun player(context: Context): ExoPlayer {
        playerInstance?.let { return it }
        synchronized(this) {
            playerInstance?.let { return it }
            val app = context.applicationContext
            val audioAttributes = AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build()
            val loadControl = DefaultLoadControl.Builder()
                .setBufferDurationsMs(15_000, 60_000, 1_000, 2_500)
                .build()
            val renderers = object : DefaultRenderersFactory(app) {
                override fun buildAudioSink(
                    context: Context,
                    enableFloatOutput: Boolean,
                    enableAudioTrackPlaybackParams: Boolean
                ): AudioSink =
                    DefaultAudioSink.Builder(context)
                        .setEnableFloatOutput(enableFloatOutput)
                        .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                        .setAudioProcessors(arrayOf(EightDAudioProcessor()))
                        .build()
            }
            val exo = ExoPlayer.Builder(app, renderers)
                .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
                .setHandleAudioBecomingNoisy(true)
                .setLoadControl(loadControl)
                .setSeekBackIncrementMs(10_000)
                .setSeekForwardIncrementMs(10_000)
                .build()
            // Added before any screen's listener, so it sees an error first.
            LinkRecovery.attach(app, exo)
            playerInstance = exo
            return exo
        }
    }

    fun playerOrNull(): ExoPlayer? = playerInstance

    /** Where each streamed song's sound comes from, for lyric videos. */
    val audioSources = java.util.concurrent.ConcurrentHashMap<String, Pair<Uri, DataSource.Factory>>()

    /** What the lock screen and notification show. */
    fun metadata(info: StreamInfo): androidx.media3.common.MediaMetadata =
        androidx.media3.common.MediaMetadata.Builder()
            .setTitle(info.title)
            .setArtist(info.channelName)
            .setArtworkUri(info.thumbnailUrl.takeIf { it.isNotBlank() }?.let(Uri::parse))
            .build()

    /** Upstream HTTP factory with per-stream headers (proxy OkHttp when rotating, Cronet otherwise). */
    fun upstreamFactory(http: CronetClient, headers: Map<String, String>): DataSource.Factory {
        val rotator = http.rotator
        if (rotator != null && rotator.isEnabled()) {
            // Chosen per request, so each URL leaves from the IP that minted it.
            return OkHttpDataSource.Factory(rotator.routedCalls)
                .setDefaultRequestProperties(headers)
        }
        val engine = http.cronetEngine
        return if (engine != null) {
            CronetDataSource.Factory(engine, httpExecutor)
                .setDefaultRequestProperties(headers)
                .setConnectionTimeoutMs(30_000)
                .setReadTimeoutMs(30_000)
                .setHandleSetCookieRequests(true)
        } else {
            OkHttpDataSource.Factory(http.okHttpClient)
                .setDefaultRequestProperties(headers)
        }
    }

    /** 500 MB LRU stream cache in cacheDir/streams so replays are instant. */
    fun cachedFactory(context: Context, http: CronetClient, headers: Map<String, String>): DataSource.Factory =
        CacheDataSource.Factory()
            .setCache(simpleCache(context.applicationContext))
            .setUpstreamDataSourceFactory(ChunkedDataSource.Factory(upstreamFactory(http, headers)))
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    /** Caches the opening of a track's audio, using the same URL and headers playback will use. */
    suspend fun preload(context: Context, http: CronetClient, info: StreamInfo, bytes: Long) {
        val audio = info.bestAudio() ?: return
        val source = cachedFactory(context, http, info.headers + audio.headers)
            .createDataSource() as CacheDataSource
        val spec = androidx.media3.datasource.DataSpec.Builder()
            .setUri(audio.url)
            .setLength(bytes)
            .build()
        val writer = androidx.media3.datasource.cache.CacheWriter(source, spec, null, null)
        kotlinx.coroutines.coroutineScope {
            val canceller = launch {
                try {
                    kotlinx.coroutines.awaitCancellation()
                } finally {
                    writer.cancel()
                }
            }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching { writer.cache() }
            }
            canceller.cancel()
        }
    }

    /**
     * Resolves the requested quality cap (0 = Auto, max 2160) into video+audio DASH sources,
     * a muxed fallback, or the HLS/DASH manifest. Subtitles ride on the primary source.
     */
    fun buildMediaSource(
        context: Context,
        http: CronetClient,
        info: StreamInfo,
        qualityHeight: Int,
        subtitles: List<SubtitleTrack> = info.subtitles,
        audioOnly: Boolean = false
    ): MediaSource? {
        val cap = if (qualityHeight <= 0) 2160 else qualityHeight
        val baseHeaders = LinkedHashMap<String, String>()
        baseHeaders.putAll(info.headers)

        fun headersFor(extra: Map<String, String>): Map<String, String> {
            val out = LinkedHashMap(baseHeaders)
            out.putAll(extra)
            return out
        }

        val subtitleConfigs = subtitles.distinctBy { it.languageCode + it.url }.map { sub ->
            MediaItem.SubtitleConfiguration.Builder(Uri.parse(sub.url))
                .setMimeType(MimeTypes.TEXT_VTT)
                .setLanguage(sub.languageCode)
                .setLabel(sub.label)
                .setSelectionFlags(C.SELECTION_FLAG_DEFAULT)
                .build()
        }

        val video: VideoStream? = pickVideo(info, cap)
        val audio = info.bestAudio()
        val sound = audio?.let { it.url to it.headers } ?: info.bestMuxedFor(cap)?.let { it.url to it.headers }
        sound?.let { (url, extra) -> audioSources[info.videoId] = Uri.parse(url) to cachedFactory(context, http, headersFor(extra)) }

        fun videoItem(stream: VideoStream): MediaItem {
            val mime = if (stream.mimeType.contains("webm", true)) MimeTypes.VIDEO_WEBM else MimeTypes.VIDEO_MP4
            val builder = MediaItem.Builder()
                .setUri(stream.url)
                .setMimeType(mime)
                .setMediaId(info.videoId)
                .setMediaMetadata(metadata(info))
                .setSubtitleConfigurations(subtitleConfigs)
            return builder.build()
        }

        fun audioItem(): MediaItem? {
            val a = audio ?: return null
            val mime = if (a.mimeType.contains("webm", true)) MimeTypes.AUDIO_WEBM else MimeTypes.AUDIO_MP4
            return MediaItem.Builder()
                .setUri(a.url)
                .setMimeType(mime)
                .setMediaId(info.videoId)
                .setMediaMetadata(metadata(info))
                .build()
        }

        // Audio-only mode (rare fallback for music-like content)
        if (audioOnly && audio != null) {
            val ds = cachedFactory(context, http, headersFor(audio.headers))
            val item = audioItem() ?: return null
            return ProgressiveMediaSource.Factory(ds).createMediaSource(item)
        }

        // Preferred: separate DASH video + audio muxed by MergingMediaSource at playback.
        if (video != null && audio != null) {
            val videoDs = cachedFactory(context, http, headersFor(video.headers))
            val audioDs = cachedFactory(context, http, headersFor(audio.headers))
            val videoSource = withCaptions(context, videoDs).createMediaSource(videoItem(video))
            val audioSource = ProgressiveMediaSource.Factory(audioDs).createMediaSource(audioItem()!!)
            return MergingMediaSource(videoSource, audioSource)
        }

        // Muxed combined stream (up to 720p) as a single progressive source.
        val muxed = info.bestMuxedFor(cap)
        if (muxed != null) {
            val ds = cachedFactory(context, http, headersFor(muxed.headers))
            return withCaptions(context, ds).createMediaSource(videoItem(muxed))
        }

        // Video-only with no audio track available.
        if (video != null) {
            val ds = cachedFactory(context, http, headersFor(video.headers))
            return withCaptions(context, ds).createMediaSource(videoItem(video))
        }

        // HLS / DASH manifests (live streams).
        if (info.hlsUrl.isNotBlank()) {
            val ds = cachedFactory(context, http, headersFor(emptyMap()))
            return HlsMediaSource.Factory(ds).createMediaSource(
                MediaItem.Builder().setUri(info.hlsUrl).setMediaId(info.videoId).setMediaMetadata(metadata(info)).build()
            )
        }
        if (info.dashUrl.isNotBlank()) {
            val ds = cachedFactory(context, http, headersFor(emptyMap()))
            return DashMediaSource.Factory(ds).createMediaSource(
                MediaItem.Builder().setUri(info.dashUrl).setMediaId(info.videoId).setMediaMetadata(metadata(info)).build()
            )
        }
        return null
    }

    /**
     * Only this factory reads an item's subtitle list; ProgressiveMediaSource ignores it.
     * DefaultDataSource lets it open the saved caption file as well as web links.
     */
    private fun withCaptions(context: Context, upstream: DataSource.Factory) =
        DefaultMediaSourceFactory(DefaultDataSource.Factory(context, upstream))

    /** The picture height [buildMediaSource] would play from [info] under [cap]. */
    fun heightFor(info: StreamInfo, cap: Int): Int {
        val limit = if (cap <= 0) 2160 else cap
        val video = pickVideo(info, limit)
        return if (video != null && info.bestAudio() != null) video.height
        else info.bestMuxedFor(limit)?.height ?: video?.height ?: 0
    }

    private fun pickVideo(info: StreamInfo, cap: Int): VideoStream? {
        val pool = info.videoStreams.filter { it.height > 0 }
        if (pool.isEmpty()) return null
        val under = pool.filter { it.height <= cap }
        if (under.isNotEmpty()) {
            val bestHeight = under.maxOf { it.height }
            // Prefer AVC/AAC-friendly mp4 at the chosen height, then highest fps.
            return under.filter { it.height == bestHeight }
                .sortedWith(compareByDescending<VideoStream> { it.isMp4 && it.isAvc }.thenByDescending { it.fps }.thenByDescending { it.bitrate })
                .first()
        }
        return pool.minByOrNull { it.height }
    }

    /** Default header map for a user-agent, used when a stream carries no headers of its own. */
    fun defaultHeaders(userAgent: String): Map<String, String> = mapOf(
        "User-Agent" to userAgent.ifBlank { DefaultClients.list.clients.first().effectiveUserAgent },
        "Accept-Language" to "en-US,en;q=0.9"
    )

    fun headerMapFor(client: ClientEntry): Map<String, String> = mapOf(
        "User-Agent" to client.effectiveUserAgent,
        "Accept-Language" to "en-US,en;q=0.9"
    )

    /** Plain uncached HTTP factory used by downloads. */
    fun plainHttpFactory(http: CronetClient, headers: Map<String, String>): DataSource.Factory {
        val rotator = http.rotator
        if (rotator != null && rotator.isEnabled()) {
            // Chosen per request, so each URL leaves from the IP that minted it.
            return OkHttpDataSource.Factory(rotator.routedCalls)
                .setDefaultRequestProperties(headers)
        }
        val engine = http.cronetEngine
        return if (engine != null) {
            CronetDataSource.Factory(engine, httpExecutor)
                .setDefaultRequestProperties(headers)
                .setConnectionTimeoutMs(30_000)
                .setReadTimeoutMs(30_000)
        } else {
            OkHttpDataSource.Factory(http.okHttpClient).setDefaultRequestProperties(headers)
        }
    }

    /** Fallback factory when a Cronet client has no bound context. */
    @Suppress("unused")
    private fun defaultHttpFactory(headers: Map<String, String>): DataSource.Factory =
        DefaultHttpDataSource.Factory().setDefaultRequestProperties(headers)
}
