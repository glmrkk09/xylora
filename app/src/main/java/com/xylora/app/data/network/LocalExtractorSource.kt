package com.xylora.app.data.network

import com.xylora.app.AppLog
import com.xylora.app.domain.AudioStream
import com.xylora.app.domain.Channel
import com.xylora.app.domain.Playlist
import com.xylora.app.domain.PlaylistDetail
import com.xylora.app.domain.SearchFilter
import com.xylora.app.domain.StreamInfo
import com.xylora.app.domain.SubtitleTrack
import com.xylora.app.domain.VideoItem
import com.xylora.app.domain.VideoStream
import com.xylora.app.domain.parseDurationText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.schabi.newpipe.extractor.Image
import org.schabi.newpipe.extractor.ListExtractor
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.Page
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.channel.ChannelExtractor
import org.schabi.newpipe.extractor.channel.ChannelInfoItem
import org.schabi.newpipe.extractor.channel.tabs.ChannelTabExtractor
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.stream.AudioStream as NpAudioStream
import org.schabi.newpipe.extractor.stream.StreamInfo as NpStreamInfo
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import org.schabi.newpipe.extractor.stream.SubtitlesStream
import org.schabi.newpipe.extractor.stream.VideoStream as NpVideoStream

/**
 * Layer 1: NewPipeExtractor with its bundled Innertube clients. Pure Kotlin parsing of
 * YouTube's own API responses. All HTTP goes through Cronet via [CronetDownloader].
 */
class LocalExtractorSource @JvmOverloads constructor(
    private val http: CronetClient,
    private val clients: ClientsJsonStore,
    private val rotator: ProxyRotator? = null
) : StreamSource {

    override val priority: Int = 2
    override val name: String = "LocalExtractor"

    private val downloader = CronetDownloader(http)
    private val extractionGate = Mutex()

    init {
        runCatching {
            NewPipe.init(downloader, Localization("en", "US"), ContentCountry("US"))
        }.onFailure { AppLog.error("Extractor", "Could not start the extractor", it) }
    }

    private fun service() = NewPipe.getService(ServiceList.YouTube.serviceId)

    private fun defaultHeaders(): Map<String, String> = mapOf(
        "User-Agent" to clients.activeUserAgent,
        "Accept-Language" to "en-US,en;q=0.9"
    )

    private fun mediaHeadersFor(url: String): Map<String, String> =
        if (url.contains("googlevideo.com")) PlayerClient.forStreamUrl(url).mediaHeaders()
        else defaultHeaders()

    /** NewPipeExtractor's blocking downloader contract bridged onto Cronet. */
    private inner class CronetDownloader(private val http: CronetClient) : Downloader() {
        override fun execute(request: Request): Response {
            val headers = LinkedHashMap<String, String>()
            request.headers().forEach { (key, values) ->
                if (values.isNotEmpty()) headers[key] = values.joinToString("; ")
            }
            // YouTube's web endpoints expect a browser identity, not the app client's.
            if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                headers["User-Agent"] = "Mozilla/5.0 (Windows NT 10.0; Win64; x64; rv:140.0) Gecko/20100101 Firefox/140.0"
            }
            val method = request.httpMethod() ?: "GET"
            // ReChord: "up next" is never read here and its request often hangs the whole extraction.
            if (request.url().contains("/youtubei/v1/next")) {
                return Response(200, "OK", emptyMap(), EMPTY_NEXT, request.url())
            }
            val body = request.dataToSend()
            return try {
                val resp = runBlocking(Dispatchers.IO) {
                    http.request(
                        url = request.url(),
                        method = method,
                        headers = headers,
                        body = body,
                        timeoutMs = 12_000L
                    )
                }
                Response(resp.code, resp.message, resp.headers, resp.text, resp.url)
            } catch (e: Throwable) {
                throw java.io.IOException(e.message ?: "network error", e)
            }
        }
    }

    override suspend fun resolve(videoId: String): StreamInfo? = withContext(Dispatchers.IO) {
        var result: StreamInfo? = null
        var attempt = 0
        var retry = true
        // One extraction at a time: the player JavaScript work collapses when raced.
        extractionGate.withLock {
            while (result == null && retry && attempt < EXTRACTION_ATTEMPTS) {
                if (attempt > 0) delay(1_000L * attempt)
                attempt++
                val outcome = extract(videoId)
                result = outcome.first
                retry = outcome.second
            }
        }
        result
    }

    /** The stream, and whether a failure is worth another go. */
    private suspend fun extract(videoId: String): Pair<StreamInfo?, Boolean> {
        val startGeneration = rotator?.currentGeneration() ?: -1
        return try {
            val extractor = service().getStreamExtractor("https://www.youtube.com/watch?v=$videoId")
            val info = NpStreamInfo.getInfo(extractor)
            val headers = defaultHeaders()
            val videos = info.videoOnlyStreams.mapNotNull { it.toVideoStream(true) }
            val muxed = info.videoStreams.mapNotNull { it.toVideoStream(false) }
            val audios = info.audioStreams.mapNotNull { it.toAudioStream() }
            if (videos.isEmpty() && muxed.isEmpty() && audios.isEmpty()) return null to false
            val subs = runCatching {
                info.subtitles.mapNotNull { it.toSubtitle() }
            }.getOrDefault(emptyList())
            val related = runCatching {
                info.relatedStreams.filterIsInstance<StreamInfoItem>().mapNotNull { mapStreamItem(it) }
            }.getOrDefault(emptyList())
            StreamInfo(
                videoId = videoId,
                title = info.name.orEmpty(),
                channelId = extractChannelId(info.uploaderUrl.orEmpty()),
                channelName = info.uploaderName.orEmpty(),
                durationSec = info.duration.toInt().coerceAtLeast(0),
                views = info.viewCount.coerceAtLeast(0L),
                uploadDate = info.textualUploadDate.orEmpty(),
                thumbnailUrl = info.thumbnails.bestImageUrl().ifBlank { defaultThumb(videoId) },
                description = runCatching { info.description?.content.orEmpty() }.getOrDefault(""),
                videoStreams = videos,
                audioStreams = audios,
                muxedStreams = muxed,
                subtitles = subs,
                source = name,
                isLive = info.streamType == StreamType.LIVE_STREAM,
                related = related,
                headers = headers,
                storyboard = runCatching {
                    // The sharpest set of preview frames on offer.
                    info.previewFrames.maxByOrNull { it.frameWidth }?.let {
                        com.xylora.app.domain.Storyboard(
                            it.urls, it.frameWidth, it.frameHeight, it.totalCount,
                            it.durationPerFrame, it.framesPerPageX, it.framesPerPageY
                        )
                    }
                }.getOrNull()
            ) to false
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            noteFailure(e, startGeneration)
            // A verdict about the video, or a missing platform method, will not change on retry.
            null to (e !is ContentNotAvailableException && e !is LinkageError)
        }
    }

    override suspend fun search(query: String): List<VideoItem> =
        searchPage(query, SearchFilter.ALL, null)?.videos ?: emptyList()

    override suspend fun searchPage(query: String, filter: SearchFilter, next: Any?): SourcePage? =
        withContext(Dispatchers.IO) {
            try {
                val extractor = service().getSearchExtractor(query)
                val page: ListExtractor.InfoItemsPage<org.schabi.newpipe.extractor.InfoItem> = if (next is Page) {
                    extractor.getPage(next)
                } else {
                    extractor.fetchPage()
                    extractor.initialPage
                }
                val items = page.items
                val videos = items.filterIsInstance<StreamInfoItem>().mapNotNull { mapStreamItem(it) }
                val channels = items.filterIsInstance<ChannelInfoItem>().mapNotNull { mapChannelItem(it) }
                val playlists = items.filterIsInstance<PlaylistInfoItem>().mapNotNull { mapPlaylistItem(it) }
                val result = when (filter) {
                    SearchFilter.ALL -> SourcePage(videos, channels, playlists, page.nextPage)
                    SearchFilter.VIDEOS -> SourcePage(videos = videos.filter { !it.isShort }, next = page.nextPage)
                    SearchFilter.CHANNELS -> SourcePage(channels = channels, next = page.nextPage)
                    SearchFilter.PLAYLISTS -> SourcePage(playlists = playlists, next = page.nextPage)
                    SearchFilter.LIVE -> SourcePage(videos = videos.filter { it.isLive }, next = page.nextPage)
                    SearchFilter.SHORT -> SourcePage(videos = videos.filter { it.isShort }, next = page.nextPage)
                }
                if (result.videos.isEmpty() && result.channels.isEmpty() && result.playlists.isEmpty() && page.nextPage == null) null else result
            } catch (e: Throwable) {
                noteFailure(e)
                null
            }
        }

    override suspend fun suggestions(query: String): List<String> = withContext(Dispatchers.IO) {
        try {
            service().suggestionExtractor.suggestionList(query).take(10)
        } catch (e: Throwable) {
            AppLog.error("Extractor", "Suggestions failed", e)
            emptyList()
        }
    }

    override suspend fun channel(channelId: String): Channel? = withContext(Dispatchers.IO) {
        try {
            val extractor: ChannelExtractor = service().getChannelExtractor(channelUrl(channelId))
            extractor.fetchPage()
            Channel(
                id = channelId,
                name = extractor.name.orEmpty(),
                avatarUrl = extractor.avatars.bestImageUrl(),
                subscriberCount = runCatching { extractor.subscriberCount }.getOrDefault(0L).coerceAtLeast(0L),
                description = runCatching { extractor.description }.getOrDefault("").orEmpty(),
                bannerUrl = runCatching { extractor.banners.bestImageUrl() }.getOrDefault("")
            )
        } catch (e: Throwable) {
            noteFailure(e)
            null
        }
    }

    override suspend fun channelVideos(channelId: String, tab: String, next: Any?): SourcePage? =
        withContext(Dispatchers.IO) {
            try {
                val svc = service()
                val channelExtractor = svc.getChannelExtractor(channelUrl(channelId))
                channelExtractor.fetchPage()
                val tabs = runCatching { channelExtractor.tabs }.getOrDefault(emptyList())
                val wantSuffix = when (tab.lowercase()) {
                    "shorts" -> "/shorts"
                    "playlists" -> "/playlists"
                    "live" -> "/streams"
                    else -> "/videos"
                }
                val selected = tabs.firstOrNull { it.url.trimEnd('/').endsWith(wantSuffix, ignoreCase = true) }
                    ?: if (tab.lowercase() == "videos") tabs.firstOrNull() else null
                    ?: return@withContext SourcePage()
                val tabExtractor: ChannelTabExtractor = svc.getChannelTabExtractor(selected)
                val page = if (next is Page) {
                    tabExtractor.getPage(next)
                } else {
                    tabExtractor.fetchPage()
                    tabExtractor.initialPage
                }
                val items = page.items
                val videos = items.filterIsInstance<StreamInfoItem>().mapNotNull { mapStreamItem(it) }
                    .let { list ->
                        when (tab.lowercase()) {
                            "shorts" -> list.map { it.copy(isShort = true) }
                            "videos" -> list.filter { !it.isShort }
                            else -> list
                        }
                    }
                val playlists = items.filterIsInstance<PlaylistInfoItem>().mapNotNull { mapPlaylistItem(it) }
                SourcePage(videos = videos, playlists = playlists, next = page.nextPage)
            } catch (e: Throwable) {
                noteFailure(e)
                null
            }
        }

    override suspend fun playlist(playlistId: String, next: Any?): PlaylistDetail? =
        withContext(Dispatchers.IO) {
            try {
                val extractor = service().getPlaylistExtractor("https://www.youtube.com/playlist?list=$playlistId")
                extractor.fetchPage()
                val page = if (next is Page) extractor.getPage(next) else extractor.initialPage
                val items = page.items.mapNotNull { item ->
                    if (item is StreamInfoItem) mapStreamItem(item) else null
                }
                PlaylistDetail(
                    id = playlistId,
                    title = extractor.name.orEmpty(),
                    channelName = runCatching { extractor.uploaderName }.getOrDefault("").orEmpty(),
                    channelId = extractChannelId(runCatching { extractor.uploaderUrl }.getOrDefault("").orEmpty()),
                    thumbnailUrl = runCatching { extractor.thumbnails.bestImageUrl() }.getOrDefault("").ifBlank {
                        items.firstOrNull()?.thumbnailUrl.orEmpty()
                    },
                    videoCount = runCatching { extractor.streamCount.toInt() }.getOrDefault(items.size),
                    videos = items,
                    next = page.nextPage
                )
            } catch (e: Throwable) {
                noteFailure(e)
                null
            }
        }

    override suspend fun trending(): SourcePage? = withContext(Dispatchers.IO) {
        try {
            val kiosk = service().kioskList.getDefaultKioskExtractor()
            kiosk.fetchPage()
            val page = kiosk.initialPage
            SourcePage(
                videos = page.items.filterIsInstance<StreamInfoItem>().mapNotNull { mapStreamItem(it) },
                next = page.nextPage
            )
        } catch (e: Throwable) {
            noteFailure(e)
            null
        }
    }

    private suspend fun noteFailure(e: Throwable, generationAtStart: Int = -1) {
        LastError.note(e)
        val msg = e.message.orEmpty() + " " + e.javaClass.simpleName
        if (msg.contains("Sign in to confirm", true) ||
            msg.contains("LOGIN_REQUIRED", true) ||
            msg.contains("SigninConfirmNotBot", true) ||
            msg.contains("not a bot", true)
        ) {
            // CronetClient already rotates inside a request on a gate. Only rotate here
            // when the generation did not change, so one ban is not counted twice.
            val current = rotator?.currentGeneration() ?: -1
            if (generationAtStart < 0 || current == generationAtStart) {
                rotator?.onBan("SigninConfirmNotBotException")
                http.clearCookies()
                clients.clearVisitorData()
                clients.bumpSessionEpoch()
            }
        }
    }

    // ---------- mapping helpers ----------

    private fun NpVideoStream.toVideoStream(videoOnly: Boolean): VideoStream? {
        val link = url ?: return null
        val headers = mediaHeadersFor(link)
        val resolutionText = runCatching { resolution }.getOrDefault("")
        val parsedHeight = runCatching { height }.getOrDefault(0).let { if (it > 0) it else parseHeight(resolutionText) }
        val parsedWidth = runCatching { width }.getOrDefault(0)
        val mime = runCatching { format?.mimeType }.getOrNull() ?: "video/mp4"
        val codecName = runCatching { codec }.getOrNull().orEmpty()
        return VideoStream(
            url = link,
            mimeType = mime,
            codec = codecName,
            qualityLabel = resolutionText,
            width = parsedWidth,
            height = parsedHeight,
            fps = runCatching { fps }.getOrDefault(30).let { if (it > 0) it else 30 },
            bitrate = runCatching { bitrate.toLong() }.getOrDefault(0L),
            contentLength = 0L,
            itag = runCatching { itag }.getOrDefault(0),
            headers = headers
        )
    }

    private fun NpAudioStream.toAudioStream(): AudioStream? {
        val link = url ?: return null
        val headers = mediaHeadersFor(link)
        val mime = runCatching { format?.mimeType }.getOrNull() ?: "audio/mp4"
        return AudioStream(
            url = link,
            mimeType = mime,
            codec = runCatching { codec }.getOrNull().orEmpty(),
            bitrate = runCatching { bitrate.toLong() }.getOrDefault(0L),
            contentLength = 0L,
            itag = runCatching { itag }.getOrDefault(0),
            headers = headers
        )
    }

    private fun SubtitlesStream.toSubtitle(): SubtitleTrack? {
        val link = url ?: return null
        val ext = runCatching { extension }.getOrNull()?.lowercase().orEmpty()
        val vttUrl = if (ext != "vtt" && link.contains("youtube.com/api/timedtext")) {
            link.replace(Regex("([?&])fmt=[^&]*&?"), "$1").trimEnd('&', '?') + "&fmt=vtt"
        } else link
        val extOut = if (ext == "vtt" || link.contains("youtube.com/api/timedtext")) "vtt" else ext.ifBlank { "vtt" }
        val lang = runCatching { languageTag }.getOrNull()?.ifBlank { null }
            ?: runCatching { locale?.language }.getOrNull().orEmpty().ifBlank { "en" }
        val label = runCatching { displayLanguageName }.getOrNull()?.ifBlank { null } ?: lang
        return SubtitleTrack(
            url = vttUrl,
            languageCode = lang,
            label = label,
            format = extOut,
            autoGenerated = runCatching { isAutoGenerated }.getOrDefault(false)
        )
    }

    private fun mapStreamItem(item: StreamInfoItem): VideoItem? {
        val id = extractVideoId(item.url.orEmpty())
        if (id.isBlank()) return null
        val type = item.streamType
        return VideoItem(
            id = id,
            title = item.name.orEmpty(),
            channelId = extractChannelId(item.uploaderUrl.orEmpty()),
            channelName = item.uploaderName.orEmpty(),
            thumbnailUrl = item.thumbnails.bestImageUrl().ifBlank { defaultThumb(id) },
            durationSec = item.duration.coerceAtLeast(0L).toInt(),
            views = item.viewCount.coerceAtLeast(0L),
            uploadedAt = item.textualUploadDate.orEmpty(),
            isLive = type == StreamType.LIVE_STREAM || type == StreamType.AUDIO_LIVE_STREAM,
            channelAvatarUrl = runCatching { item.uploaderAvatars.bestImageUrl() }.getOrDefault(""),
            isShort = runCatching { item.isShortFormContent }.getOrDefault(false)
        )
    }

    private fun mapChannelItem(item: ChannelInfoItem): Channel? {
        val id = extractChannelId(item.url.orEmpty())
        if (id.isBlank()) return null
        return Channel(
            id = id,
            name = item.name.orEmpty(),
            avatarUrl = item.thumbnails.bestImageUrl(),
            subscriberCount = item.subscriberCount.coerceAtLeast(0L),
            description = item.description.orEmpty(),
            videoCount = item.streamCount.coerceAtLeast(0L)
        )
    }

    private fun mapPlaylistItem(item: PlaylistInfoItem): Playlist? {
        val id = extractPlaylistId(item.url.orEmpty())
        if (id.isBlank()) return null
        return Playlist(
            id = id,
            title = item.name.orEmpty(),
            channelName = item.uploaderName.orEmpty(),
            videoCount = item.streamCount.coerceAtLeast(0L).toInt(),
            thumbnailUrl = item.thumbnails.bestImageUrl(),
            channelId = extractChannelId(item.uploaderUrl.orEmpty())
        )
    }

    companion object {
        private const val EXTRACTION_ATTEMPTS = 3

        /** NewPipe rejects JSON under fifty characters, hence the padding. */
        private const val EMPTY_NEXT =
            """{"responseContext":{},"contents":{},"currentVideoEndpoint":{},"trackingParams":""}"""

        fun defaultThumb(videoId: String): String = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

        fun channelUrl(channelId: String): String =
            if (channelId.startsWith("http")) channelId
            else if (channelId.startsWith("@")) "https://www.youtube.com/$channelId"
            else "https://www.youtube.com/channel/$channelId"

        fun parseHeight(resolution: String): Int {
            Regex("(\\d{3,4})p").find(resolution)?.let { return it.groupValues[1].toIntOrNull() ?: 0 }
            return parseDurationText(resolution)
        }

        fun extractVideoId(url: String): String {
            if (url.isBlank()) return ""
            Regex("[?&]v=([A-Za-z0-9_-]{6,})").find(url)?.let { return it.groupValues[1] }
            if (url.contains("youtu.be/")) return url.substringAfter("youtu.be/").substringBefore("?").substringBefore("&")
            if (url.contains("/shorts/")) return url.substringAfter("/shorts/").substringBefore("?").substringBefore("/")
            if (url.contains("/live/")) return url.substringAfter("/live/").substringBefore("?").substringBefore("/")
            if (url.contains("/embed/")) return url.substringAfter("/embed/").substringBefore("?").substringBefore("/")
            return url.substringBefore("?").trimEnd('/').substringAfterLast('/')
        }

        fun extractChannelId(url: String): String {
            if (url.isBlank()) return ""
            if (url.contains("/channel/")) return url.substringAfter("/channel/").substringBefore("?").substringBefore("/")
            Regex("youtube\\.com/(@[A-Za-z0-9_.-]+)").find(url)?.let { return it.groupValues[1] }
            return url.trimEnd('/').substringAfterLast('/')
        }

        fun extractPlaylistId(url: String): String {
            if (url.isBlank()) return ""
            Regex("[?&]list=([A-Za-z0-9_-]+)").find(url)?.let { return it.groupValues[1] }
            return url.substringBefore("?").trimEnd('/').substringAfterLast('/')
        }

        fun List<Image>.bestImageUrl(): String {
            if (isEmpty()) return ""
            val known = filter { it.height > 0 }
            return (known.maxByOrNull { it.height } ?: lastOrNull())?.url.orEmpty()
        }
    }
}
