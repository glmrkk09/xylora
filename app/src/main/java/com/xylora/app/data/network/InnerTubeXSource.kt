package com.xylora.app.data.network

import android.content.Context
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeLogLevel
import com.metrolist.innertubex.InnerTubeLogger
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.ExtractedStream
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.StreamResolveException
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.innertubex.extraction.TokenProviderCapabilities
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.extraction.generateClientPlaybackNonce
import com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind
import com.metrolist.innertubex.models.YouTubeLocale
import com.xylora.app.AppLog
import com.xylora.app.domain.AudioStream
import com.xylora.app.domain.StreamInfo
import com.xylora.app.domain.VideoItem
import com.xylora.app.domain.VideoStream
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Primary source: stream resolution on the InnerTubeX library (client catalog,
 * cipher tiers, PoTokens), with probe-before-use and refused-client exclusions.
 *
 * Added on top: every request goes out through the IP rotator, and a bot check seen during a
 * failed extraction changes identity and tries once more. Search and browse stay with the
 * other sources.
 */
class InnerTubeXSource internal constructor(
    context: Context,
    private val http: CronetClient,
    private val clients: ClientsJsonStore,
    private val session: YouTubeSession,
    private val poTokens: PoTokenGenerator,
    private val rotator: ProxyRotator,
    private val governor: GateGovernor
) : StreamSource {

    override val priority: Int = 1
    override val name: String = "InnerTubeX"

    private val prefs = context.applicationContext
        .getSharedPreferences("innertubex_player_config", Context.MODE_PRIVATE)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Count of bot checks seen; a failed attempt compares it before and after. */
    private val gates = AtomicInteger(0)

    private class Minted(val videoId: String, val profileId: String)

    private val minted = ConcurrentHashMap<String, Minted>()
    private val excluded = ConcurrentHashMap<String, ConcurrentHashMap<String, Long>>()
    private val verdicts = ConcurrentHashMap<String, String>()

    /** Sends each request through whichever proxy is active right now, and watches for bot checks. */
    private val routing = Interceptor { chain ->
        val request = chain.request()
        val viaProxy = rotator.activeSpec()
        val generation = rotator.currentGeneration()
        val response: Response = try {
            if (viaProxy == null) chain.proceed(request)
            else rotator.currentClient().newBuilder()
                .callTimeout(20, TimeUnit.SECONDS)
                .build()
                .newCall(request)
                .execute()
        } catch (e: IOException) {
            // Count one dead proxy once, however many requests it was carrying.
            if (viaProxy != null && !chain.call().isCanceled() && rotator.currentGeneration() == generation) {
                rotator.onTransportFailure()
            }
            throw e
        }
        if (isBotCheck(response)) gates.incrementAndGet()
        response
    }

    private fun isBotCheck(response: Response): Boolean {
        val path = response.request.url.encodedPath
        if (!path.contains("/youtubei/")) return false
        if (response.code == 429 || response.code == 403) return true
        if (!path.endsWith("/player")) return false
        val head = runCatching { response.peekBody(128L * 1024).string() }.getOrDefault("")
        // Not LOGIN_REQUIRED alone: age-restricted tracks answer with that too.
        return head.contains("not a bot", true) || head.contains("SigninConfirmNotBot", true)
    }

    private val ktor = HttpClient(OkHttp) {
        engine { preconfigured = http.okHttpClient.newBuilder().addInterceptor(routing).build() }
        install(ContentNegotiation) {
            json(Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true })
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 30_000
            connectTimeoutMillis = 15_000
            socketTimeoutMillis = 20_000
        }
        expectSuccess = false
    }

    private val logger = InnerTubeLogger { event ->
        if (event.level != InnerTubeLogLevel.DEBUG && event.level != InnerTubeLogLevel.INFO) {
            // The details carry which client was refused and why.
            val details = event.details.entries.joinToString { "${it.key}=${it.value}" }
            AppLog.error("InnerTubeX", "${event.tag}: ${event.message}" + if (details.isEmpty()) "" else " [$details]")
        }
    }

    private val repository = object : PlayerConfigRepository {
        override val enabled: Boolean = true
        override val sourceUrl: String = PLAYER_CONFIG_URL
        override val defaultSourceUrl: String = PLAYER_CONFIG_URL
        override var cachedJson: String
            get() = prefs.getString("json", "").orEmpty()
            set(value) { prefs.edit().putString("json", value).apply() }
        override var cachedAtMs: Long
            get() = prefs.getLong("cached_at_ms", 0L)
            set(value) { prefs.edit().putLong("cached_at_ms", value).apply() }
        override var cachedSourceUrl: String
            get() = prefs.getString("source_url", "").orEmpty()
            set(value) { prefs.edit().putString("source_url", value).apply() }
        override var cachedEtag: String
            get() = prefs.getString("etag", "").orEmpty()
            set(value) { prefs.edit().putString("etag", value).apply() }
    }

    private val tokenProvider = object : TokenProvider {
        override val capabilities: TokenProviderCapabilities
            get() = TokenProviderCapabilities(
                providers = if (poTokens.isAvailable()) setOf(PoTokenProviderKind.WEB_BOTGUARD) else emptySet(),
                usesWebView = true
            )

        override suspend fun getPoToken(
            videoId: String,
            visitorData: String,
            cookie: String?
        ): com.metrolist.innertubex.extraction.PoTokenResult? =
            poTokens.getWebClientPoToken(videoId, visitorData)?.let {
                com.metrolist.innertubex.extraction.PoTokenResult(
                    playerRequestToken = it.playerRequestToken,
                    streamingDataToken = it.streamingDataToken,
                    visitorData = visitorData
                )
            }

        override suspend fun close() = poTokens.close()
    }

    private val innerTube = InnerTube(ktor, logger = logger)
    private val remoteStore = RemotePlayerConfigStore(ktor, repository, logger)
    private val cipherService = YouTubeCipherService(ktor, remoteStore, logger)
    private val extractor = InnerTubeExtractor(
        configParser = YtConfigParserImpl(ktor, innerTube, remoteStore, logger, cipherService),
        cipherService = cipherService,
        innerTube = innerTube,
        tokenProvider = tokenProvider,
        logger = logger
    )

    /** Pays the cold costs (player config, cipher solver, BotGuard) before the first track needs them. */
    fun warm() {
        scope.launch {
            try {
                syncSession()
                extractor.prewarm()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                AppLog.error("InnerTubeX", "Warm-up failed", e)
            }
        }
    }

    private suspend fun syncSession() {
        clients.load()
        val signedIn = session.isSignedIn()
        if (signedIn) withTimeoutOrNull(2_500L) { session.ensureScope() }
        innerTube.replaceSession(
            cookie = if (signedIn) session.cookieHeader() else null,
            visitorData = clients.ensureVisitorData(),
            dataSyncId = if (signedIn) session.dataSyncId else null,
            authUser = if (signedIn) session.authUser else "0",
            useLoginForBrowse = innerTube.useLoginForBrowse,
            delegatedSessionId = if (signedIn) session.pageId else null
        )
        innerTube.locale = YouTubeLocale(gl = java.util.Locale.getDefault().country.ifBlank { "US" }, hl = "en")
    }

    /** Why the last attempt said this video can never play, or null. */
    fun verdict(videoId: String): String? = verdicts[videoId]

    override suspend fun search(query: String): List<VideoItem> = emptyList()

    override suspend fun searchPage(
        query: String,
        filter: com.xylora.app.domain.SearchFilter,
        next: Any?
    ): SourcePage? = null

    override suspend fun resolve(videoId: String): StreamInfo? = resolve(videoId, 0)

    /** [videoHeight] 0 asks for audio only; anything else asks for MP4 video up to that height, with AAC. */
    override suspend fun resolve(videoId: String, videoHeight: Int): StreamInfo? = withContext(Dispatchers.IO) {
        verdicts.remove(videoId)
        var recovered = false
        var triedDirect = false
        while (true) {
            val proxied = rotator.activeSpec() != null
            val gatesBefore = gates.get()
            val epoch = clients.sessionEpoch()
            val found = try {
                syncSession()
                attempt(videoId, videoHeight)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                // Error too: a linkage failure in extraction code must not kill the app.
                LastError.note(e)
                if (e is StreamResolveException) {
                    when (e.reason) {
                        StreamResolveException.Reason.AGE_RESTRICTED -> verdicts[videoId] = "This track is age-restricted."
                        StreamResolveException.Reason.UNAVAILABLE -> verdicts[videoId] = "This track is unavailable."
                        else -> Unit
                    }
                }
                null
            }
            if (found != null) {
                governor.onSuccess()
                return@withContext found
            }
            // A dead or blocked proxy fails every client, so try once without it.
            if (proxied && !triedDirect && verdicts[videoId] == null) {
                triedDirect = true
                rotator.standDown("no playable stream through the proxy")
                continue
            }
            if (recovered || gates.get() == gatesBefore || !recover(epoch)) return@withContext null
            recovered = true
        }
        @Suppress("UNREACHABLE_CODE")
        null
    }

    private suspend fun recover(seenEpoch: Int): Boolean =
        governor.recover(seenEpoch, { clients.sessionEpoch() }) {
            if (session.isSignedIn()) {
                AppLog.error("Proxy", "Signed-in bot check; refreshing session scope")
                rotator.alert("Bot check detected", "", "Signed in, refreshing your session")
                session.refreshScope()
                runCatching { poTokens.close() }
                clients.bumpSessionEpoch()
            } else {
                AppLog.error("Proxy", "Bot check; changing identity")
                rotator.onBan("bot check")
                rotator.awaitRotation()
                session.clearCookies()
                clients.clearVisitorData()
                clients.bumpSessionEpoch()
                clients.ensureVisitorData(refresh = true)
                runCatching { poTokens.reset() }
            }
        }

    private suspend fun attempt(videoId: String, videoHeight: Int): StreamInfo? {
        val signedIn = session.isSignedIn()
        // Signed in, try for the Premium tier first and keep it only if it really is one.
        if (signedIn && videoHeight == 0) {
            val premium = walk(videoId, videoHeight, premium = true)
            if (premium != null && (premium.audioStreams.firstOrNull()?.bitrate ?: 0L) >= MIN_PREMIUM_BPS) {
                return premium
            }
            return walk(videoId, videoHeight) ?: premium
        }
        return walk(videoId, videoHeight)
    }

    /** Asks InnerTubeX, probes the answer, and on a bad URL skips that client and asks again. */
    private suspend fun walk(videoId: String, videoHeight: Int, premium: Boolean = false): StreamInfo? {
        val skip = mutableSetOf<String>()
        var uploaded = false
        repeat(ATTEMPTS) {
            val wantVideo = videoHeight > 0
            val stream = extractor.extract(
                videoId = videoId,
                hints = ContentHints(
                    isUploaded = true.takeIf { uploaded },
                    wantVideo = wantVideo,
                    maxVideoHeight = videoHeight.takeIf { wantVideo }
                )
                    .withPremium(premium)
                    .withStreamCapabilities(allowHls = false, allowSabr = false, allowBoundedRange = true),
                excludedClients = excludedFor(videoId) + skip,
                audioQuality = when {
                    wantVideo -> AudioQuality.MP4
                    premium -> AudioQuality.HIGH
                    else -> AudioQuality.AUTO
                },
                clientPlaybackNonce = generateClientPlaybackNonce()
            ) ?: return null
            // SABR can't be played here, and live belongs to the sources that serve HLS.
            if (stream.sabrBootstrap != null || stream.mediaMetadata?.isLive == true || isLiveUrl(stream.audioUrl)) {
                return null
            }
            val video = stream.videoUrl
            if (wantVideo && (video == null || !stream.audioIsMp4() ||
                    stream.videoMimeType?.startsWith("video/mp4") != true)
            ) return null

            val viaProxy = rotator.activeSpec()
            val client = viaProxy?.let { rotator.currentClient() } ?: http.okHttpClient
            var verdict = MediaProbe.probe(client, stream.audioUrl, stream.headers)
            if (verdict == MediaProbe.Result.OK && wantVideo && video != null) {
                verdict = MediaProbe.probe(client, video, stream.headers)
            }
            if (verdict == MediaProbe.Result.OK) return toInfo(videoId, stream)
            if (verdict == MediaProbe.Result.UNREACHABLE && viaProxy != null &&
                rotator.activeSpec() == viaProxy
            ) rotator.onTransportFailure()

            AppLog.error("InnerTubeX", "${stream.profileId} gave a $verdict URL for $videoId")
            if (verdict == MediaProbe.Result.REFUSED) {
                runCatching { cipherService.refreshAfterStreamRejection() }
                // A signed-in refusal can mean this is the user's own upload.
                if (!uploaded && session.isSignedIn()) uploaded = true
            }
            skip += stream.profileId
        }
        return null
    }

    private fun ExtractedStream.audioIsMp4() = mimeType?.startsWith("audio/mp4") == true

    private fun isLiveUrl(url: String) =
        url.contains("live=1") || url.contains("yt_live_broadcast")

    private fun toInfo(videoId: String, stream: ExtractedStream): StreamInfo {
        if (minted.size > 128) minted.clear()
        val owner = Minted(videoId, stream.profileId)
        minted[stream.audioUrl] = owner
        val video = stream.videoUrl?.let { url ->
            minted[url] = owner
            val height = stream.videoHeight ?: 0
            VideoStream(
                url = url,
                mimeType = stream.videoMimeType?.substringBefore(';') ?: "video/mp4",
                codec = stream.videoCodecs.orEmpty(),
                qualityLabel = if (height > 0) "${height}p" else "",
                width = stream.videoWidth ?: 0,
                height = height,
                bitrate = (stream.videoBitrate ?: 0).toLong(),
                contentLength = stream.videoContentLengthBytes ?: 0L,
                itag = stream.videoItag ?: 0,
                headers = stream.headers
            )
        }
        val meta = stream.mediaMetadata
        return StreamInfo(
            videoId = videoId,
            title = meta?.title.orEmpty(),
            channelId = meta?.channelId.orEmpty(),
            channelName = meta?.author.orEmpty(),
            durationSec = meta?.durationSeconds?.toInt() ?: 0,
            views = meta?.viewCount?.toLongOrNull() ?: 0L,
            thumbnailUrl = meta?.thumbnails?.maxByOrNull { it.width ?: 0 }?.url
                ?: LocalExtractorSource.defaultThumb(videoId),
            videoStreams = listOfNotNull(video),
            audioStreams = listOf(
                AudioStream(
                    url = stream.audioUrl,
                    mimeType = stream.mimeType?.substringBefore(';') ?: "audio/webm",
                    codec = stream.codecs.orEmpty(),
                    bitrate = (stream.bitrate ?: 0).toLong(),
                    contentLength = stream.contentLengthBytes ?: 0L,
                    itag = stream.itag,
                    headers = stream.headers
                )
            ),
            source = "InnerTubeX:${stream.profileId}",
            headers = stream.headers
        )
    }

    private fun excludedFor(videoId: String): Set<String> {
        val entries = excluded[videoId] ?: return emptySet()
        val now = System.currentTimeMillis()
        entries.entries.removeAll { it.value <= now }
        return entries.keys.toSet()
    }

    /** googlevideo refused [url] while playing: skip the client that minted it for this video. */
    fun onRefused(url: String) {
        val owner = minted.remove(url) ?: return
        excluded.getOrPut(owner.videoId) { ConcurrentHashMap() }[owner.profileId] =
            System.currentTimeMillis() + EXCLUDE_MS
        scope.launch { runCatching { cipherService.refreshAfterStreamRejection() } }
    }

    private companion object {
        const val PLAYER_CONFIG_URL =
            "https://raw.githubusercontent.com/MetrolistGroup/faraday/master/registry/player_configs.json"
        const val ATTEMPTS = 5
        const val EXCLUDE_MS = 10L * 60 * 1000
        const val MIN_PREMIUM_BPS = 220_000L
    }
}
