package com.xylora.app.data.network

import com.xylora.app.AppLog
import com.xylora.app.data.lyrics.LyricLine
import com.xylora.app.domain.Channel
import com.xylora.app.domain.Playlist
import com.xylora.app.domain.SearchFilter
import com.xylora.app.domain.VideoItem
import com.xylora.app.domain.parseDurationText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The YouTube Music catalogue: everything Xylora lists comes from here, so
 * browsing only ever shows music. Stream links are still resolved elsewhere.
 */
class MusicCatalog(private val client: OkHttpClient) {

    suspend fun search(query: String, filter: SearchFilter, token: Any?): SourcePage? {
        val params = when (filter) {
            SearchFilter.CHANNELS -> ARTISTS
            SearchFilter.PLAYLISTS -> PLAYLISTS
            else -> SONGS
        }
        val continuation = token as? String
        val path = if (continuation == null) "search" else "search?ctoken=$continuation&continuation=$continuation&type=next"
        val root = post(path, WEB_REMIX, WEB_VERSION) {
            if (continuation == null) {
                put("query", query)
                put("params", params)
            }
        } ?: return null

        val rows = root.all("musicResponsiveListItemRenderer")
        val next = root.all("nextContinuationData").firstNotNullOfOrNull { it.string("continuation") }
        val page = when (filter) {
            SearchFilter.CHANNELS -> SourcePage(channels = rows.mapNotNull(::artist), next = next)
            SearchFilter.PLAYLISTS -> SourcePage(playlists = rows.mapNotNull(::playlist), next = next)
            else -> SourcePage(videos = rows.mapNotNull(::song).distinctBy { it.id }, next = next)
        }
        return page.takeIf { it.videos.isNotEmpty() || it.channels.isNotEmpty() || it.playlists.isNotEmpty() }
    }

    /** YouTube Music's own "radio" for a song: what plays after it. */
    suspend fun radio(videoId: String): List<VideoItem> {
        val root = post("next", WEB_REMIX, WEB_VERSION) {
            put("videoId", videoId)
            put("playlistId", "RDAMVM$videoId")
            put("isAudioOnly", true)
        } ?: return emptyList()
        return root.all("playlistPanelVideoRenderer").mapNotNull { row ->
            val id = row.string("videoId") ?: return@mapNotNull null
            val title = row["title"].runs().joinToString("")
            if (id == videoId || title.isBlank()) return@mapNotNull null
            VideoItem(
                id = id,
                title = title,
                channelName = row["longBylineText"].runs().joinToString("").substringBefore(" • ").trim(),
                thumbnailUrl = artwork(row),
                durationSec = parseDurationText(row["lengthText"].runs().joinToString("")),
            )
        }.distinctBy { it.id }
    }

    /** The playing video's Lyrics tab, timed where YouTube Music has timings. */
    suspend fun lyrics(videoId: String): List<LyricLine>? {
        val next = post("next", WEB_REMIX, WEB_VERSION) { put("videoId", videoId) } ?: return null
        val browseId = next.all("browseEndpoint")
            .mapNotNull { it.string("browseId") }
            .firstOrNull { it.startsWith("MPLY") } ?: return null
        // Only the mobile client is given the timings.
        val page = post("browse", ANDROID_MUSIC, ANDROID_VERSION) { put("browseId", browseId) } ?: return null
        val timed = page.all("cueRange").size
        if (timed == 0) return null
        return page.all("timedLyricsData").ifEmpty { listOf(page) }
            .flatMap { it.objects() }
            .mapNotNull { node ->
                val text = node.string("lyricLine") ?: return@mapNotNull null
                val cue = node["cueRange"] as? JsonObject ?: return@mapNotNull null
                val start = cue.string("startTimeMilliseconds")?.toLongOrNull() ?: return@mapNotNull null
                LyricLine(
                    timeMs = start,
                    text = if (text.trim() == "♪") "" else text.trim(),
                    sungUntilMs = cue.string("endTimeMilliseconds")?.toLongOrNull(),
                )
            }
            .distinctBy { it.timeMs }
            .sortedBy { it.timeMs }
            .takeIf { it.isNotEmpty() }
    }

    // ---------- Rows ----------

    private fun song(row: JsonObject): VideoItem? {
        val id = (row["playlistItemData"] as? JsonObject)?.string("videoId")
            ?: row.all("watchEndpoint").firstNotNullOfOrNull { it.string("videoId") }
            ?: return null
        val columns = columns(row)
        val title = columns.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return null
        val details = columns.getOrNull(1).orEmpty().split(" • ").map { it.trim() }
        val channelId = row.all("browseEndpoint")
            .mapNotNull { it.string("browseId") }
            .firstOrNull { it.startsWith("UC") }.orEmpty()
        return VideoItem(
            id = id,
            title = title,
            channelId = channelId,
            channelName = details.firstOrNull { it != "Song" }.orEmpty(),
            thumbnailUrl = artwork(row),
            durationSec = details.lastOrNull { DURATION.matches(it) }?.let(::parseDurationText) ?: 0,
        )
    }

    private fun artist(row: JsonObject): Channel? {
        val id = browseId(row)?.takeIf { it.startsWith("UC") } ?: return null
        val name = columns(row).firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
        return Channel(id = id, name = name, avatarUrl = artwork(row))
    }

    private fun playlist(row: JsonObject): Playlist? {
        val id = browseId(row)?.takeIf { it.startsWith("VL") }?.removePrefix("VL") ?: return null
        val columns = columns(row)
        val title = columns.getOrNull(0)?.takeIf { it.isNotBlank() } ?: return null
        return Playlist(
            id = id,
            title = title,
            channelName = columns.getOrNull(1).orEmpty().substringBefore(" • "),
            thumbnailUrl = artwork(row),
        )
    }

    private fun browseId(row: JsonObject): String? =
        ((row["navigationEndpoint"] as? JsonObject)?.get("browseEndpoint") as? JsonObject)?.string("browseId")

    private fun columns(row: JsonObject): List<String> =
        (row["flexColumns"] as? JsonArray).orEmpty().map { column ->
            ((column as? JsonObject)?.get("musicResponsiveListItemFlexColumnRenderer") as? JsonObject)
                ?.get("text").runs().joinToString("")
        }

    /** Largest thumbnail, asked for at a size worth filling the player with. */
    private fun artwork(row: JsonObject): String {
        val url = row.all("thumbnails").lastOrNull()?.string("url") ?: return ""
        return url.replace(SIZE, "=w544-h544")
    }

    // ---------- Transport ----------

    private suspend fun post(
        path: String,
        clientName: String,
        version: String,
        body: JsonObjectBuilder.() -> Unit,
    ): JsonObject? = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject {
                put("context", buildJsonObject {
                    put("client", buildJsonObject {
                        put("clientName", clientName)
                        put("clientVersion", version)
                        put("hl", "en")
                    })
                })
                body()
            }.toString()
            val join = if ('?' in path) "&" else "?"
            val request = Request.Builder()
                .url("$BASE/$path${join}prettyPrint=false")
                .header("Origin", "https://music.youtube.com")
                .header("Referer", "https://music.youtube.com/")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    AppLog.error("YouTube Music", "$path returned HTTP ${response.code}")
                    null
                } else {
                    Json.parseToJsonElement(response.body?.string().orEmpty()) as? JsonObject
                }
            }
        }.onFailure { AppLog.error("YouTube Music", "$path failed", it) }.getOrNull()
    }

    // ---------- JSON ----------

    private fun JsonElement.objects(): List<JsonObject> {
        val out = ArrayList<JsonObject>()
        fun walk(element: JsonElement) {
            when (element) {
                is JsonObject -> {
                    out.add(element)
                    element.values.forEach(::walk)
                }
                is JsonArray -> element.forEach(::walk)
                else -> Unit
            }
        }
        walk(this)
        return out
    }

    /** Every value stored under [key] anywhere below here, arrays flattened. */
    private fun JsonElement.all(key: String): List<JsonObject> = objects().flatMap { node ->
        when (val value = node[key]) {
            is JsonObject -> listOf(value)
            is JsonArray -> value.filterIsInstance<JsonObject>()
            else -> emptyList()
        }
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonElement?.runs(): List<String> =
        ((this as? JsonObject)?.get("runs") as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.string("text") }

    private companion object {
        const val BASE = "https://music.youtube.com/youtubei/v1"
        const val WEB_REMIX = "WEB_REMIX"
        const val WEB_VERSION = "1.20250101.01.00"
        const val ANDROID_MUSIC = "ANDROID_MUSIC"
        const val ANDROID_VERSION = "7.21.50"
        const val SONGS = "EgWKAQIIAWoMEA4QChADEAQQCRAF"
        const val ARTISTS = "EgWKAQIgAWoMEA4QChADEAQQCRAF"
        const val PLAYLISTS = "EgeKAQQoAEABagwQDhAKEAMQBBAJEAU="
        val DURATION = Regex("""\d{1,2}(:\d{2}){1,2}""")
        val SIZE = Regex("""=w\d+-h\d+""")
    }
}
