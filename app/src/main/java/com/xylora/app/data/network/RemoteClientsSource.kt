package com.xylora.app.data.network

import com.xylora.app.AppLog
import com.xylora.app.domain.SearchFilter
import com.xylora.app.domain.StreamInfo
import com.xylora.app.domain.VideoItem
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * Layer 1: Innertube /player through the InnerTubeX client inventory.
 *
 * Walks clients in priority order, mints BotGuard PoTokens for web clients, turns
 * signature/n-obfuscated formats into direct URLs, then probes the best media streams
 * before handing them to ExoPlayer. A bot gate triggers one identity change per resolve:
 * anonymous rotates IP + clears cookies/visitorData, signed in refreshes the session
 * scope and PoTokens without touching the proxy pool.
 */
class RemoteClientsSource internal constructor(
    private val http: CronetClient,
    private val clients: ClientsJsonStore,
    private val session: YouTubeSession,
    private val poTokens: PoTokenGenerator? = null,
    private val rotator: ProxyRotator? = null,
    governor: GateGovernor? = null
) : StreamSource {

    private val governor = governor ?: GateGovernor()

    override val priority: Int = 3
    override val name: String = "RemoteClients"

    private val excludedUntil = ConcurrentHashMap<String, Long>()
    private val unplayableUntil = ConcurrentHashMap<String, Long>()
    private val inflight = ConcurrentHashMap<String, CompletableDeferred<StreamInfo?>>()
    private val inflightLock = Mutex()
        private val health = ClientHealth()

    private enum class Probe { OK, REFUSED, UNREACHABLE }

    private data class VerifyOutcome(val info: StreamInfo?, val refused: Boolean)

    override suspend fun resolve(videoId: String): StreamInfo? = withContext(Dispatchers.IO) {
        clients.load()
        val key = "${clients.sessionEpoch()}:$videoId"
        val (deferred, owner) = inflightLock.withLock {
            val existing = inflight[key]
            if (existing != null) existing to false
            else {
                val created = CompletableDeferred<StreamInfo?>()
                inflight[key] = created
                created to true
            }
        }
        if (!owner) return@withContext deferred.await()
        var result: StreamInfo? = null
        try {
            result = resolveInternal(videoId, key)
            return@withContext result
        } finally {
            inflight.remove(key, deferred)
            deferred.complete(result)
        }
    }

    private suspend fun resolveInternal(videoId: String, key: String): StreamInfo? {
        val now = System.currentTimeMillis()
        unplayableUntil[key]?.let { until ->
            if (until > now) return null
            unplayableUntil.remove(key)
        }

        var gateRetries = 0
        while (true) {
            val signedIn = session.isSignedIn()
            if (signedIn) session.ensureScope() else clients.ensureVisitorData()
            val epoch = clients.sessionEpoch()
            var tokenAttempted = false
            var token: PoTokenResult? = null

            var sawMediaRefusal = false
            var sawTransportFailure = false
            var sawDefinitiveUnplayable = false
            var restartedForGate = false
            // Stable sort: your clients.json order holds, failing clients just move to the back.
            val list = clients.clients().sortedBy { if (health.isWeak(it.name)) 1 else 0 }
            for (client in list) {
                if (client.isLoginRequired && !signedIn) continue
                if (excludedUntil["$epoch:$videoId:${client.name}"]?.let { it > System.currentTimeMillis() } == true) continue

                val needsToken = client.requiresWebPoToken || client.needsVisitorBoundPlayerToken
                val clientToken = if (client.usesWebPoTokens || needsToken) {
                    if (!tokenAttempted) {
                        tokenAttempted = true
                        token = mintToken(videoId)
                    }
                    token
                } else null
                if (needsToken && (clientToken == null || clientToken.playerRequestToken.isBlank())) continue

                val result = Innertube.player(http, clients, session, client, videoId, clientToken)
                if (result.transportError != null) {
                    sawTransportFailure = true
                    continue
                }
                if (result.botGate) {
                    health.failed(client.name)
                    if (gateRetries < 1 && recover(epoch, signedIn, "player gate: ${result.reason.take(100)}")) {
                        gateRetries++
                        restartedForGate = true
                        break
                    }
                    return null
                }
                if (!result.playable) {
                    if (result.status == "ERROR" || result.status == "UNPLAYABLE") sawDefinitiveUnplayable = true
                    continue
                }

                val responseRoot = result.root ?: continue
                val info = Innertube.parseStreamInfo(
                    root = responseRoot,
                    client = client,
                    videoId = videoId,
                    streamingPot = clientToken?.streamingDataToken
                ) ?: continue

                val verify = verifyMedia(info)
                if (verify.info != null) {
                    health.succeeded(client.name)
                    governor.onSuccess()
                    return verify.info
                }
                if (verify.refused) health.failed(client.name)
                if (verify.refused) sawMediaRefusal = true
                // This client's URLs were refused or unreachable: skip it for this video for a while.
                if (excludedUntil.size > 512) excludedUntil.clear()
                excludedUntil["$epoch:$videoId:${client.name}"] = System.currentTimeMillis() + EXCLUDED_TTL_MS
                if (verify.refused) {
                    AppLog.error("YouTube API", "Media probe refused for ${client.name} on $videoId")
                } else {
                    AppLog.error("YouTube API", "Media probe unreachable for ${client.name} on $videoId")
                }
            }

            if (restartedForGate) continue

            if (sawMediaRefusal && !signedIn && gateRetries < 1 &&
                recover(epoch, signedIn, "media probe refused")
            ) {
                gateRetries++
                continue
            }

            if (sawDefinitiveUnplayable && !sawTransportFailure && gateRetries == 0) {
                if (unplayableUntil.size > 512) unplayableUntil.clear()
                unplayableUntil[key] = System.currentTimeMillis() + UNPLAYABLE_TTL_MS
            }
            return null
        }
    }

    private suspend fun recover(seenEpoch: Int, signedIn: Boolean, reason: String): Boolean =
        governor.recover(seenEpoch, { clients.sessionEpoch() }) {
            if (signedIn) {
                AppLog.error("Proxy", "Signed-in $reason; refreshing session scope")
                rotator?.alert("Request blocked", "", "Signed in, refreshing your session")
                session.refreshScope()
                runCatching { poTokens?.close() }
                clients.bumpSessionEpoch()
            } else {
                rotateAnonymous(reason)
            }
        }

    /** Lazily mints the web-client PoToken pair once per resolve (manual Setting as fallback). */
    private suspend fun mintToken(videoId: String): PoTokenResult? {
        var token = if (poTokens != null && poTokens.isAvailable()) {
            poTokens.getWebClientPoToken(videoId, clients.visitorData)
        } else null
        if (token == null && clients.poToken.isNotBlank()) {
            token = PoTokenResult(
                playerRequestToken = clients.poToken,
                streamingDataToken = clients.poToken
            )
        }
        return token
    }

    /** Anonymous ban: rotate IP, wait for the graph reset, then mint fresh visitorData. */
    private suspend fun rotateAnonymous(reason: String) {
        rotator?.onBan(reason)
        rotator?.awaitRotation()
        session.clearCookies()
        clients.clearVisitorData()
        clients.bumpSessionEpoch()
        clients.ensureVisitorData(refresh = true)
        runCatching { poTokens?.reset() }
    }

    // ---------- Media probe  ----------

    private fun verifyMedia(info: StreamInfo): VerifyOutcome {
        var refused = false
        val hasAudio = info.audioStreams.isNotEmpty()
        val hasVideo = info.videoStreams.isNotEmpty()
        val hasMuxed = info.muxedStreams.isNotEmpty()
        var audioOk = false
        var videoOk = false
        var muxedOk = false

        info.audioStreams.maxByOrNull { it.bitrate }?.let { best ->
            when (probeStream(best.url, best.headers)) {
                Probe.OK -> audioOk = true
                Probe.REFUSED -> refused = true
                Probe.UNREACHABLE -> Unit
            }
        }
        info.videoStreams.maxByOrNull { it.height * 100L + it.fps + it.bitrate / 1_000_000 }?.let { best ->
            when (probeStream(best.url, best.headers)) {
                Probe.OK -> videoOk = true
                Probe.REFUSED -> refused = true
                Probe.UNREACHABLE -> Unit
            }
        }
        info.muxedStreams.maxByOrNull { it.height * 100L + it.fps + it.bitrate / 1_000_000 }?.let { best ->
            when (probeStream(best.url, best.headers)) {
                Probe.OK -> muxedOk = true
                Probe.REFUSED -> refused = true
                Probe.UNREACHABLE -> Unit
            }
        }

        val muxedUsable = hasMuxed && muxedOk
        val videoUsable = hasVideo && videoOk
        val audioUsable = hasAudio && audioOk
        val adaptiveUsable = (videoUsable && (audioUsable || !hasAudio)) || (!hasVideo && audioUsable)
        val playable = muxedUsable || adaptiveUsable
        if (!playable) return VerifyOutcome(null, refused)

        val filtered = info.copy(
            videoStreams = if (videoUsable) info.videoStreams else emptyList(),
            audioStreams = if (audioUsable) info.audioStreams else emptyList(),
            muxedStreams = if (muxedUsable) info.muxedStreams else emptyList()
        )
        return VerifyOutcome(filtered, refused)
    }

    private fun probeStream(url: String, headers: Map<String, String>): Probe =
        when (MediaProbe.probe(http.activeClient(), url, headers)) {
            MediaProbe.Result.OK -> Probe.OK
            MediaProbe.Result.REFUSED -> Probe.REFUSED
            MediaProbe.Result.UNREACHABLE -> Probe.UNREACHABLE
        }

    // ---------- Search / browse ----------

    override suspend fun search(query: String): List<VideoItem> =
        searchPage(query, SearchFilter.ALL, null)?.videos ?: emptyList()

    override suspend fun searchPage(query: String, filter: SearchFilter, next: Any?): SourcePage? =
        withContext(Dispatchers.IO) {
            clients.load()
            if (session.isSignedIn()) session.ensureScope() else clients.ensureVisitorData()
            val continuation = (next as? String)?.takeIf { it.isNotBlank() }
            val all = clients.clients()
            // Music-web search answers with music shelf renderers the generic parser
            // ignores, so try the plain YouTube clients first and WEB_REMIX last.
            val musicOnly = all.filter { it.name == "WEB_REMIX" || it.name == "ANDROID_MUSIC" }
            val ordered = all.filter { it.name != "WEB_REMIX" && it.name != "ANDROID_MUSIC" } + musicOnly
            for (client in ordered) {
                if (client.isLoginRequired && !session.isSignedIn()) continue
                val root = Innertube.search(http, clients, session, client, query, continuation) ?: continue
                val parsed = Innertube.parseSearch(root) ?: continue
                val page = when (filter) {
                    SearchFilter.ALL -> SourcePage(
                        videos = parsed.videos,
                        channels = parsed.channels,
                        playlists = parsed.playlists,
                        next = parsed.next
                    )
                    SearchFilter.VIDEOS -> SourcePage(
                        videos = parsed.videos.filter { !it.isShort },
                        next = parsed.next
                    )
                    SearchFilter.CHANNELS -> SourcePage(channels = parsed.channels, next = parsed.next)
                    SearchFilter.PLAYLISTS -> SourcePage(playlists = parsed.playlists, next = parsed.next)
                    SearchFilter.LIVE -> SourcePage(
                        videos = parsed.videos.filter { it.isLive },
                        next = parsed.next
                    )
                    SearchFilter.SHORT -> SourcePage(
                        videos = parsed.videos.filter { it.isShort },
                        next = parsed.next
                    )
                }
                if (page.videos.isEmpty() && page.channels.isEmpty() && page.playlists.isEmpty()) continue
                return@withContext page
            }
            null
        }

    private companion object {
        const val EXCLUDED_TTL_MS = 10L * 60 * 1000
        const val UNPLAYABLE_TTL_MS = 10L * 60 * 1000
    }
}
