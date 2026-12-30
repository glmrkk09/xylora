package com.xylora.app.data.network

import com.xylora.app.AppLog
import com.xylora.app.domain.AudioStream
import com.xylora.app.domain.Channel
import com.xylora.app.domain.Playlist
import com.xylora.app.domain.StreamInfo
import com.xylora.app.domain.SubtitleTrack
import com.xylora.app.domain.VideoItem
import com.xylora.app.domain.VideoStream
import com.xylora.app.domain.parseCountText
import com.xylora.app.domain.parseDurationText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.schabi.newpipe.extractor.services.youtube.YoutubeJavaScriptPlayerManager
import org.schabi.newpipe.extractor.utils.Parser
import java.net.URLEncoder

/** Outcome of one /player call, shaped so the source can classify bans vs unplayable. */
data class PlayerResult(
    val root: JsonObject?,
    val httpCode: Int = 0,
    val status: String? = null,
    val reason: String = "",
    val botGate: Boolean = false,
    val transportError: String? = null
) {
    val playable: Boolean get() = httpCode in 200..299 && root != null && status == "OK"
}

/**
 * Direct Innertube JSON client (InnerTubeX / ReChord request rules):
 * endpoint/origin routing per client, web client session scope + SAPISIDHASH,
 * visitor-bound player poToken only for TVHTML5_SIMPLY-family clients,
 * NewPipe signature/n deobfuscation, and per-stream PlayerClient media headers.
 */
object Innertube {
    private const val API_KEY = "AIzaSyAO_FJ2SlqU8Q4STEHLGCilw_Y9_11qcW8"
    private const val BASE_WWW = "https://www.youtube.com/youtubei/v1"
    private const val BASE_MUSIC = "https://music.youtube.com/youtubei/v1"
    private const val BASE_STUDIO = "https://studio.youtube.com/youtubei/v1"
    private const val BASE_MWEB = "https://m.youtube.com/youtubei/v1"
    private const val ORIGIN_WWW = "https://www.youtube.com"
    private const val ORIGIN_MUSIC = "https://music.youtube.com"
    private const val ORIGIN_STUDIO = "https://studio.youtube.com"
    private const val ORIGIN_MWEB = "https://m.youtube.com"
    private const val EMBED_REFERER = "https://www.reddit.com/"
    private const val EMBED_URL = "https://www.youtube.com/embed/"
    private const val AB = "en-US,en;q=0.9"
    private const val CPN_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private data class Route(val apiBase: String, val origin: String, val referer: String)

    fun parse(text: String): JsonElement? = try {
        json.parseToJsonElement(text)
    } catch (_: Throwable) {
        null
    }

    private fun route(client: ClientEntry, endpoint: String): Route = when {
        endpoint == "player" && client.musicPlayerEndpoint ->
            Route(BASE_MUSIC, ORIGIN_MUSIC, "$ORIGIN_MUSIC/")
        client.name == "WEB_REMIX" ->
            Route(BASE_MUSIC, ORIGIN_MUSIC, "$ORIGIN_MUSIC/")
        client.name == "WEB_CREATOR" ->
            Route(BASE_STUDIO, ORIGIN_STUDIO, "$ORIGIN_STUDIO/")
        client.name == "MWEB" ->
            Route(BASE_MWEB, ORIGIN_MWEB, "$ORIGIN_MWEB/")
        else ->
            Route(BASE_WWW, ORIGIN_WWW, "$ORIGIN_WWW/")
    }

    private fun versionFor(client: ClientEntry, session: YouTubeSession): String =
        if (client.name == "WEB_REMIX") session.clientVersion?.takeIf { it.isNotBlank() } ?: client.version
        else client.version

    fun buildContext(
        client: ClientEntry,
        visitorData: String,
        dataSyncId: String? = null,
        versionOverride: String? = null
    ): JsonObject = buildJsonObject {
        if (client.isEmbedded) {
            putJsonObject("thirdParty") { put("embedUrl", EMBED_REFERER) }
        }
        putJsonObject("client") {
            put("clientName", client.name)
            put("clientVersion", versionOverride ?: client.version)
            client.androidSdkVersion?.let { put("androidSdkVersion", it.toString()) }
            client.osName?.takeIf { it.isNotBlank() }?.let { put("osName", it) }
            client.osVersion?.takeIf { it.isNotBlank() }?.let { put("osVersion", it) }
            client.deviceMake?.takeIf { it.isNotBlank() }?.let { put("deviceMake", it) }
            client.deviceModel?.takeIf { it.isNotBlank() }?.let { put("deviceModel", it) }
            client.platform?.takeIf { it.isNotBlank() }?.let { put("platform", it) }
            put("gl", "US")
            put("hl", "en")
            if (visitorData.isNotBlank()) put("visitorData", visitorData)
            if (client.hasUserAgentInContext) put("userAgent", client.effectiveUserAgent)
        }
        putJsonObject("user") {
            put("lockedSafetyMode", false)
            if (client.isLoginSupported && !dataSyncId.isNullOrBlank()) put("onBehalfOfUser", dataSyncId)
        }
        putJsonObject("request") {
            putJsonArray("internalExperimentFlags") {}
            put("useSsl", true)
        }
    }

    /** InnerTubeX injects PREF hl/gl into every login-capable client request, even anonymous. */
    private fun effectivePrefCookie(cookie: String?): String {
        val prefEng = "PREF=hl=en&gl=US"
        if (cookie.isNullOrBlank()) return prefEng
        val prefParts = ArrayList<String>()
        val otherParts = ArrayList<String>()
        for (part in cookie.split(';').map { it.trim() }.filter { it.isNotEmpty() }) {
            if (part.startsWith("PREF=", ignoreCase = true)) {
                part.substringAfter('=').split('&')
                    .filterTo(prefParts) { !it.startsWith("hl=") && !it.startsWith("gl=") }
            } else {
                otherParts.add(part)
            }
        }
        prefParts.add(0, "hl=en")
        prefParts.add(1, "gl=US")
        otherParts.add("PREF=" + prefParts.joinToString("&"))
        return otherParts.joinToString("; ")
    }

    private fun buildHeaders(
        clients: ClientsJsonStore,
        session: YouTubeSession,
        client: ClientEntry,
        route: Route,
        version: String,
        includePageId: Boolean
    ): Map<String, String> {
        val headers = LinkedHashMap<String, String>()
        headers["User-Agent"] = client.effectiveUserAgent
        headers["Accept-Language"] = AB
        headers["X-Goog-Api-Format-Version"] = "1"
        headers["X-YouTube-Client-Name"] = client.clientNumber.toString()
        headers["X-YouTube-Client-Version"] = version
        headers["Origin"] = route.origin
        headers["X-Origin"] = route.origin
        headers["Referer"] = if (client.isEmbedded) EMBED_REFERER else route.referer
        clients.visitorData.takeIf { it.isNotBlank() }?.let { headers["X-Goog-Visitor-Id"] = it }
        if (client.isLoginSupported) {
            val cookie = session.cookieHeader().takeIf { session.isSignedIn() }
            headers["Cookie"] = effectivePrefCookie(cookie)
            if (cookie != null) {
                headers["X-Goog-AuthUser"] = session.authUser
                if (includePageId) {
                    session.pageId?.takeIf { it.isNotBlank() }?.let { headers["X-Goog-PageId"] = it }
                }
                YouTubeSession.sapisidFrom(cookie)?.let { sapisid ->
                    headers["Authorization"] = YouTubeSession.sapisidHash(sapisid, route.origin)
                }
            }
        }
        return headers
    }

    suspend fun player(
        http: CronetClient,
        clients: ClientsJsonStore,
        session: YouTubeSession,
        client: ClientEntry,
        videoId: String,
        poToken: PoTokenResult? = null
    ): PlayerResult {
        if (session.isSignedIn()) session.ensureScope()
        clients.ensureVisitorData()
        val route = route(client, "player")
        val version = client.version
        val dataSyncId = if (client.isLoginSupported) session.dataSyncId else null
        val sts = if (client.usesSignatureTimestamp) {
            runCatching { YoutubeJavaScriptPlayerManager.getSignatureTimestamp(videoId) }.getOrNull()
        } else null
        val playerToken = if (client.needsVisitorBoundPlayerToken) poToken?.playerRequestToken?.takeIf { it.isNotBlank() } else null
        val body = buildJsonObject {
            put("context", buildContext(client, clients.visitorData, dataSyncId, version))
            put("videoId", videoId)
            if (client.usesSignatureTimestamp || client.isEmbedded) {
                putJsonObject("playbackContext") {
                    putJsonObject("contentPlaybackContext") {
                        if (!client.musicPlayerEndpoint) put("html5Preference", "HTML5_PREF_WANTS")
                        if (client.usesSignatureTimestamp && sts != null) put("signatureTimestamp", sts)
                    }
                }
            }
            if (client.isEmbedded) {
                putJsonObject("thirdParty") { put("embedUrl", EMBED_URL + videoId) }
            }
            if (!playerToken.isNullOrBlank()) {
                putJsonObject("serviceIntegrityDimensions") { put("poToken", playerToken) }
            }
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            if (!client.musicPlayerEndpoint) put("videoCheckOk", true)
        }.toString()
        val headers = buildHeaders(clients, session, client, route, version, includePageId = true)
        val url = "${route.apiBase}/player?prettyPrint=false&key=$API_KEY"
        val resp = try {
            http.postJson(
                url = url,
                json = body,
                headers = headers,
                timeoutMs = 20_000L,
                retries = 0,
                withCookies = false,
                handleBan = false
            )
        } catch (e: Throwable) {
            AppLog.error("YouTube API", "player transport failed (${client.name})", e)
            return PlayerResult(null, status = null, reason = e.message.orEmpty(), transportError = e.message ?: "network")
        }
        val root = parse(resp.text) as? JsonObject
        val statusObj = root.obj("playabilityStatus")
        val status = statusObj.str("status")
        val reason = statusObj.str("reason").orEmpty()
        val gate = isBotGate(resp.code, status, reason, resp.text)
        if (!resp.isSuccessful) {
            AppLog.error("YouTube API", "player HTTP ${resp.code} (${client.name}) reason=${reason.take(120)}")
        }
        return PlayerResult(root, resp.code, status, reason, gate)
    }

    fun isBotGate(httpCode: Int, status: String?, reason: String, body: String): Boolean {
        if (httpCode == 403 || httpCode == 429) return true
        val text = reason + "\n" + body.take(16_384)
        return text.contains("not a bot", true) ||
            text.contains("SigninConfirmNotBotException", true) ||
            text.contains("unusual traffic", true) ||
            text.contains("confirm you are not a robot", true)
    }

    suspend fun search(
        http: CronetClient,
        clients: ClientsJsonStore,
        session: YouTubeSession,
        client: ClientEntry,
        query: String,
        continuation: String?
    ): JsonObject? {
        if (session.isSignedIn()) session.ensureScope()
        clients.ensureVisitorData()
        val route = route(client, "search")
        val version = versionFor(client, session)
        val dataSyncId = if (client.isLoginSupported) session.dataSyncId else null
        val body = buildJsonObject {
            put("context", buildContext(client, clients.visitorData, dataSyncId, version))
            if (continuation.isNullOrBlank()) put("query", query) else put("continuation", continuation)
        }.toString()
        val headers = buildHeaders(clients, session, client, route, version, includePageId = false)
        val resp = try {
            http.postJson(
                url = "${route.apiBase}/search?prettyPrint=false&key=$API_KEY",
                json = body,
                headers = headers,
                timeoutMs = 20_000L,
                retries = 0,
                withCookies = false,
                handleBan = false
            )
        } catch (e: Throwable) {
            AppLog.error("YouTube API", "search request failed (${client.name})", e)
            return null
        }
        if (!resp.isSuccessful) {
            AppLog.error("YouTube API", "search returned HTTP ${resp.code} (${client.name})")
            return null
        }
        return parse(resp.text) as? JsonObject
    }

    // ---------- Player response → StreamInfo ----------

    fun mediaHeadersFor(client: ClientEntry): Map<String, String> {
        val origin = when {
            client.name == "WEB_REMIX" -> PlayerClient.MUSIC_ORIGIN
            client.name == "WEB_CREATOR" -> PlayerClient.STUDIO_ORIGIN
            client.name == "MWEB" -> PlayerClient.MWEB_ORIGIN
            client.name == "WEB" || client.name.startsWith("WEB_") || client.name.startsWith("TVHTML5") ->
                PlayerClient.YOUTUBE_ORIGIN
            else -> null
        }
        return PlayerClient(
            clientName = client.name,
            clientVersion = client.version,
            userAgent = client.effectiveUserAgent,
            origin = origin
        ).mediaHeaders()
    }

    fun parseStreamInfo(
        root: JsonObject,
        client: ClientEntry,
        videoId: String,
        streamingPot: String? = null
    ): StreamInfo? {
        val status = root.obj("playabilityStatus").str("status")
        if (status != null && !status.equals("OK", ignoreCase = true)) {
            AppLog.error("YouTube API", "Video $videoId is $status: ${root.obj("playabilityStatus").str("reason").orEmpty()}")
            return null
        }
        val streaming = root.obj("streamingData") ?: return null
        val details = root.obj("videoDetails")
        val headers = mediaHeadersFor(client)
        val cpn = newCpn()
        val pot = streamingPot?.takeIf { it.isNotBlank() && client.usesWebPoTokens }
        val muxed = streaming.arr("formats").orEmpty().mapNotNull { it as? JsonObject }
            .mapNotNull { parseVideoStream(it, headers, videoId, pot, cpn) }
            .filter { it.height in 1..2160 }
        val adaptive = streaming.arr("adaptiveFormats").orEmpty().mapNotNull { it as? JsonObject }
        val videoOnly = adaptive.mapNotNull { f ->
            val v = parseVideoStream(f, headers, videoId, pot, cpn) ?: return@mapNotNull null
            if (v.height in 1..2160) v else null
        }.distinctBy { it.itag to it.height }
        val audio = adaptive.mapNotNull { parseAudioStream(it, headers, videoId, pot, cpn) }
        if (muxed.isEmpty() && videoOnly.isEmpty() && audio.isEmpty()) return null
        val subs = parseSubtitles(root)
        val thumbs = details.obj("thumbnail").arr("thumbnails").orEmpty().mapNotNull { it as? JsonObject }
        val thumb = thumbs.lastOrNull()?.str("url").orEmpty()
        val related = parseRelated(root, thumbFallback = thumb)
        return StreamInfo(
            videoId = videoId,
            title = details.str("title") ?: root.obj("microformat").obj("playerMicroformatRenderer").str("title") ?: "Video",
            channelId = details.str("channelId") ?: "",
            channelName = details.str("author") ?: "",
            durationSec = details.str("lengthSeconds")?.toIntOrNull() ?: 0,
            views = details.str("viewCount")?.toLongOrNull() ?: 0L,
            uploadDate = root.obj("microformat").obj("playerMicroformatRenderer").str("publishDate") ?: "",
            thumbnailUrl = thumb.ifBlank { LocalExtractorSource.defaultThumb(videoId) },
            description = details.str("shortDescription") ?: "",
            videoStreams = videoOnly,
            audioStreams = audio,
            muxedStreams = muxed,
            subtitles = subs,
            source = "RemoteClients:${client.name}",
            isLive = details.str("isLiveContent") == "true" || details.str("isLive") == "true",
            related = related,
            headers = headers
        )
    }

    private fun newCpn(): String = buildString(16) {
        repeat(16) { append(CPN_CHARS[(Math.random() * CPN_CHARS.length).toInt()]) }
    }

    private fun appendQuery(url: String, key: String, value: String): String {
        if (Regex("[?&]" + Regex.escape(key) + "=").containsMatchIn(url)) return url
        val sep = if (url.contains('?')) "&" else "?"
        return "$url$sep$key=$value"
    }

    private fun withPlaybackParams(rawUrl: String, videoId: String, pot: String?, cpn: String): String? {
        var url = rawUrl
        if (url.isBlank()) return null
        url = try {
            YoutubeJavaScriptPlayerManager.getUrlWithThrottlingParameterDeobfuscated(videoId, url)
        } catch (e: Throwable) {
            AppLog.error("YouTube API", "n-parameter deobfuscation failed for $videoId", e)
            return null
        }
        if (!pot.isNullOrBlank()) {
            val encoded = URLEncoder.encode(pot, "UTF-8")
            url = appendQuery(url, "pot", encoded)
        }
        url = appendQuery(url, "cpn", cpn)
        return url
    }

    private fun resolveStreamUrl(f: JsonObject, videoId: String): String? {
        val direct = f.str("url")
        if (!direct.isNullOrBlank()) return direct
        val cipher = f.str("signatureCipher") ?: f.str("cipher") ?: return null
        val map = runCatching { Parser.compatParseMap(cipher) }.getOrNull() ?: return null
        val base = map["url"]?.takeIf { it.isNotBlank() } ?: return null
        val s = map["s"]
        if (s.isNullOrBlank()) return base
        val signature = runCatching {
            YoutubeJavaScriptPlayerManager.deobfuscateSignature(videoId, s)
        }.getOrNull() ?: return null
        val sp = map["sp"]?.takeIf { it.isNotBlank() } ?: "signature"
        return "$base&$sp=$signature"
    }

    private fun parseVideoStream(
        f: JsonObject,
        headers: Map<String, String>,
        videoId: String,
        pot: String?,
        cpn: String
    ): VideoStream? {
        val raw = resolveStreamUrl(f, videoId) ?: return null
        val url = withPlaybackParams(raw, videoId, pot, cpn) ?: return null
        val fullMime = f.str("mimeType") ?: "video/mp4"
        val mime = fullMime.substringBefore(';').trim()
        if (!mime.startsWith("video/")) return null
        val codec = Regex("codecs=\"([^\"]+)\"").find(fullMime)?.groupValues?.getOrNull(1).orEmpty()
        val height = f.str("height")?.toIntOrNull() ?: 0
        val width = f.str("width")?.toIntOrNull() ?: 0
        return VideoStream(
            url = url,
            mimeType = mime,
            codec = codec,
            qualityLabel = f.str("qualityLabel") ?: if (height > 0) "${height}p" else "",
            width = width,
            height = height,
            fps = f.str("fps")?.toIntOrNull() ?: 30,
            bitrate = f.str("bitrate")?.toLongOrNull() ?: 0L,
            contentLength = f.str("contentLength")?.toLongOrNull() ?: 0L,
            itag = f.str("itag")?.toIntOrNull() ?: 0,
            headers = PlayerClient.forStreamUrl(url).mediaHeaders().ifEmpty { headers }
        )
    }

    private fun parseAudioStream(
        f: JsonObject,
        headers: Map<String, String>,
        videoId: String,
        pot: String?,
        cpn: String
    ): AudioStream? {
        val raw = resolveStreamUrl(f, videoId) ?: return null
        val url = withPlaybackParams(raw, videoId, pot, cpn) ?: return null
        val fullMime = f.str("mimeType") ?: "audio/mp4"
        val mime = fullMime.substringBefore(';').trim()
        if (!mime.startsWith("audio/")) return null
        val codec = Regex("codecs=\"([^\"]+)\"").find(fullMime)?.groupValues?.getOrNull(1).orEmpty()
        return AudioStream(
            url = url,
            mimeType = mime,
            codec = codec,
            bitrate = f.str("bitrate")?.toLongOrNull() ?: 0L,
            contentLength = f.str("contentLength")?.toLongOrNull() ?: 0L,
            itag = f.str("itag")?.toIntOrNull() ?: 0,
            headers = PlayerClient.forStreamUrl(url).mediaHeaders().ifEmpty { headers }
        )
    }

    private fun parseSubtitles(root: JsonObject): List<SubtitleTrack> {
        val tracks = root.obj("captions").obj("playerCaptionsTracklistRenderer").arr("captionTracks") ?: return emptyList()
        return tracks.mapNotNull { el ->
            val t = el as? JsonObject ?: return@mapNotNull null
            val base = t.str("baseUrl") ?: return@mapNotNull null
            val lang = t.str("languageCode") ?: "en"
            val name = t.text("name") ?: lang
            val auto = t.str("kind")?.equals("asr", ignoreCase = true) == true
            val vtt = if (base.contains("youtube.com/api/timedtext")) {
                val stripped = base.replace(Regex("([?&])fmt=[^&]*"), "$1").trimEnd('&', '?')
                "$stripped&fmt=vtt"
            } else base
            SubtitleTrack(
                url = vtt,
                languageCode = lang,
                label = if (auto) "$name (auto)" else name,
                format = "vtt",
                autoGenerated = auto
            )
        }
    }

    private fun parseRelated(root: JsonObject, thumbFallback: String): List<VideoItem> {
        val out = ArrayList<VideoItem>()
        val seen = HashSet<String>()
        walk(root) { o ->
            val vr = o["videoRenderer"] as? JsonObject ?: return@walk
            val item = parseVideoRenderer(vr) ?: return@walk
            if (seen.add(item.id)) out.add(item)
        }
        return out.take(20)
    }

    // ---------- Search response ----------

    class SearchResult(
        val videos: List<VideoItem>,
        val channels: List<Channel>,
        val playlists: List<Playlist>,
        val next: String?
    )

    fun parseSearch(root: JsonElement?): SearchResult? {
        if (root == null) return null
        val videos = ArrayList<VideoItem>()
        val channels = ArrayList<Channel>()
        val playlists = ArrayList<Playlist>()
        val seenVideos = HashSet<String>()
        val seenChannels = HashSet<String>()
        val seenPlaylists = HashSet<String>()
        var continuation: String? = null

        walk(root) { o ->
            when {
                o.containsKey("videoRenderer") -> {
                    val vr = o["videoRenderer"] as? JsonObject
                    val item = vr?.let { parseVideoRenderer(it) }
                    if (item != null && seenVideos.add(item.id)) videos.add(item)
                }
                o.containsKey("channelRenderer") -> {
                    val cr = o["channelRenderer"] as? JsonObject
                    val ch = cr?.let { parseChannelRenderer(it) }
                    if (ch != null && seenChannels.add(ch.id)) channels.add(ch)
                }
                o.containsKey("playlistRenderer") -> {
                    val pr = o["playlistRenderer"] as? JsonObject
                    val pl = pr?.let { parsePlaylistRenderer(it) }
                    if (pl != null && seenPlaylists.add(pl.id)) playlists.add(pl)
                }
                o.containsKey("continuationCommand") -> {
                    val token = o.obj("continuationCommand").str("token")
                    if (!token.isNullOrBlank() && continuation == null) continuation = token
                }
            }
        }
        if (videos.isEmpty() && channels.isEmpty() && playlists.isEmpty()) return null
        return SearchResult(videos, channels, playlists, continuation)
    }

    private fun parseVideoRenderer(vr: JsonObject): VideoItem? {
        val id = vr.str("videoId") ?: return null
        val title = vr.text("title") ?: return null
        val owner = vr.obj("ownerText") ?: vr.obj("longBylineText") ?: vr.obj("shortBylineText")
        val channelName = owner.text() ?: ""
        val channelId = owner.channelIdFromRuns()
        val thumbs = vr.obj("thumbnail").arr("thumbnails")
        val thumbUrl = pickThumb(thumbs)
        val duration = vr.str("lengthSeconds")?.toIntOrNull()
            ?: parseDurationText(vr.text("lengthText"))
        val viewText = vr.text("viewCountText") ?: vr.text("shortViewCountText")
        val published = vr.text("publishedTimeText") ?: ""
        val live = isLiveRenderer(vr)
        val avatar = vr.obj("channelThumbnailSupportedRenderers")
            .obj("channelThumbnailWithLinkRenderer")
            .obj("thumbnail").arr("thumbnails")
            .let { pickThumb(it, preferSmallest = true) }
        return VideoItem(
            id = id,
            title = title,
            channelId = channelId,
            channelName = channelName,
            thumbnailUrl = thumbUrl.ifBlank { LocalExtractorSource.defaultThumb(id) },
            durationSec = duration,
            views = parseCountText(viewText),
            uploadedAt = published,
            isLive = live,
            channelAvatarUrl = avatar
        )
    }

    private fun parseChannelRenderer(cr: JsonObject): Channel? {
        val id = cr.str("channelId") ?: return null
        val name = cr.text("title") ?: return null
        val subs = parseCountText(cr.text("subscriberCountText") ?: cr.text("videoCountText"))
        val count = parseCountText(cr.text("videoCountText"))
        val desc = cr.text("descriptionSnippet") ?: ""
        return Channel(
            id = id,
            name = name,
            avatarUrl = pickThumb(cr.obj("thumbnail").arr("thumbnails"), preferSmallest = true),
            subscriberCount = subs,
            description = desc,
            videoCount = count
        )
    }

    private fun parsePlaylistRenderer(pr: JsonObject): Playlist? {
        val id = pr.str("playlistId") ?: return null
        val title = pr.text("title") ?: return null
        val channel = pr.obj("shortBylineText")?.text() ?: ""
        val count = pr.str("videoCount")?.toIntOrNull() ?: parseCountText(pr.text("videoCountText")).toInt()
        val thumbObj = pr.arr("thumbnails")?.firstOrNull() as? JsonObject
        val thumb = thumbObj?.obj("thumbnails")?.arr("thumbnails").let { pickThumb(it) }
        return Playlist(
            id = id,
            title = title,
            channelName = channel,
            videoCount = count,
            thumbnailUrl = thumb
        )
    }

    private fun isLiveRenderer(vr: JsonObject): Boolean {
        val badges = vr.arr("badges")
        if (badges != null) {
            for (b in badges) {
                val meta = (b as? JsonObject)?.obj("metadataBadgeRenderer") ?: continue
                val style = meta.str("style") ?: ""
                val label = meta.str("label") ?: ""
                if (style.contains("LIVE") || label.equals("LIVE", ignoreCase = true)) return true
            }
        }
        val overlays = vr.arr("thumbnailOverlays")
        if (overlays != null) {
            for (o in overlays) {
                val status = (o as? JsonObject)?.obj("thumbnailOverlayTimeStatusRenderer") ?: continue
                if (status.str("style").equals("LIVE", ignoreCase = true)) return true
            }
        }
        return vr.str("lengthSeconds") == "0" && badges != null && badges.isNotEmpty() &&
            vr.text("lengthText").isNullOrBlank() && badges.toString().contains("LIVE")
    }

    // ---------- JSON helpers ----------

    fun walk(root: JsonElement, visit: (JsonObject) -> Unit) {
        when (root) {
            is JsonObject -> {
                visit(root)
                root.values.forEach { walk(it, visit) }
            }
            is JsonArray -> root.forEach { walk(it, visit) }
            else -> Unit
        }
    }

    private fun pickThumb(thumbs: JsonArray?, preferSmallest: Boolean = false): String {
        if (thumbs == null) return ""
        val list = thumbs.mapNotNull { it as? JsonObject }.filter { !it.str("url").isNullOrBlank() }
        if (list.isEmpty()) return ""
        if (preferSmallest) {
            val small = list.minByOrNull { it.str("width")?.toIntOrNull() ?: 0 }
            return small?.str("url").orEmpty()
        }
        val preferred = list.firstOrNull { (it.str("width")?.toIntOrNull() ?: 0) in 336..1280 }
        return (preferred ?: list.last()).str("url").orEmpty()
    }
}

// ---------- JsonElement accessors ----------

fun JsonElement?.asObj(): JsonObject? = this as? JsonObject
fun JsonElement?.asArr(): JsonArray? = this as? JsonArray

fun JsonObject?.obj(key: String): JsonObject? = (this?.get(key) as? JsonObject)

fun JsonObject?.arr(key: String): JsonArray? = (this?.get(key) as? JsonArray)

fun JsonObject?.str(key: String): String? {
    val el = this?.get(key) ?: return null
    if (el is JsonNull) return null
    return (el as? JsonPrimitive)?.contentOrNull
}

fun JsonObject?.long(key: String): Long? = str(key)?.toLongOrNull()

fun JsonElement?.asText(): String? {
    if (this == null || this is JsonNull) return null
    (this as? JsonPrimitive)?.contentOrNull?.let { return it }
    val o = this as? JsonObject ?: return null
    o.str("simpleText")?.let { return it }
    val runs = o["runs"] as? JsonArray ?: return null
    return runs.joinToString("") { r -> (r as? JsonObject)?.str("text").orEmpty() }.ifBlank { null }
}

/** Reads a text node that may be either simpleText or runs. */
fun JsonObject?.text(key: String): String? = this?.get(key).asText()

/** Text for a node that is itself {simpleText | runs}. */
fun JsonObject?.text(): String? = this.asText()

/** Extracts browseId/channelId from ownerText.runs[0].navigationEndpoint.browseEndpoint. */
fun JsonObject?.channelIdFromRuns(): String {
    val runs = this?.get("runs") as? JsonArray ?: return ""
    for (r in runs) {
        val run = r as? JsonObject ?: continue
        val browse = run.obj("navigationEndpoint").obj("browseEndpoint") ?: continue
        browse.str("browseId")?.let { return it }
    }
    return ""
}
