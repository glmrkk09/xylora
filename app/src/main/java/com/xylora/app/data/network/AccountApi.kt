package com.xylora.app.data.network

import com.xylora.app.AppLog
import com.xylora.app.domain.VideoItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Signed-in YouTube Music reads. Returns nothing when signed out. */
class AccountApi(private val session: YouTubeSession, private val http: OkHttpClient) {
    private val origin = "https://music.youtube.com"

    private suspend fun post(endpoint: String, browseId: String?): JsonElement? = withContext(Dispatchers.IO) {
        if (!session.isSignedIn()) return@withContext null
        runCatching {
            session.ensureScope()
            val cookie = session.cookieHeader()
            val body = buildJsonObject {
                putJsonObject("context") {
                    putJsonObject("client") {
                        put("clientName", "WEB_REMIX")
                        put("clientVersion", session.clientVersion ?: "1.20250101.01.00")
                        put("hl", "en")
                    }
                }
                if (browseId != null) put("browseId", browseId)
            }.toString()
            val request = Request.Builder()
                .url("$origin/youtubei/v1/$endpoint?prettyPrint=false")
                .header("Cookie", cookie)
                .header("Origin", origin)
                .header("X-Origin", origin)
                .header("X-Goog-AuthUser", session.authUser)
                .apply {
                    session.pageId?.let { header("X-Goog-PageId", it) }
                    YouTubeSession.sapisidFrom(cookie)?.let { header("Authorization", YouTubeSession.sapisidHash(it, origin)) }
                }
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "HTTP ${response.code}" }
                Json.parseToJsonElement(response.body?.string().orEmpty()).also { root ->
                    // An expired session still answers 200, just with a signed-out page.
                    val signedOut = root.nodes().any {
                        (it["key"] as? JsonPrimitive)?.contentOrNull == "logged_in" &&
                            (it["value"] as? JsonPrimitive)?.contentOrNull == "0"
                    }
                    check(!signedOut) { "YouTube treated this request as signed out" }
                }
            }
        }.onFailure { AppLog.error("Account", "Could not load $endpoint ${browseId.orEmpty()}", it) }.getOrNull()
    }

    private fun JsonElement.nodes(): Sequence<JsonObject> = sequence {
        when (val e = this@nodes) {
            is JsonObject -> { yield(e); e.values.forEach { yieldAll(it.nodes()) } }
            is JsonArray -> e.forEach { yieldAll(it.nodes()) }
            else -> Unit
        }
    }

    private fun JsonElement.first(key: String): JsonElement? = nodes().firstNotNullOfOrNull { it[key] }
    private fun JsonElement.texts(): List<String> =
        nodes().mapNotNull { (it["text"] as? JsonPrimitive)?.contentOrNull }.toList()
    private fun JsonElement.string(key: String) = (first(key) as? JsonPrimitive)?.contentOrNull

    private fun rows(root: JsonElement) = root.nodes().mapNotNull {
        it["musicResponsiveListItemRenderer"] ?: it["musicTwoRowItemRenderer"]
    }

    private fun thumb(row: JsonElement) =
        (row.first("thumbnails") as? JsonArray)?.lastOrNull()?.string("url").orEmpty()

    suspend fun name(): String? = post("account/account_menu", null)?.first("accountName")?.texts()?.firstOrNull()

    /** Songs on a page: "VLLM" is Liked songs, "FEmusic_home" is the account's home. */
    suspend fun songs(browseId: String): List<VideoItem> = songsOrNull(browseId).orEmpty()

    /** Null when the request failed, empty when the page really has no songs. */
    suspend fun songsOrNull(browseId: String): List<VideoItem>? {
        val root = post("browse", browseId) ?: return null
        return rows(root).mapNotNull { row ->
            val id = row.string("videoId") ?: return@mapNotNull null
            val text = row.texts().filter { it.isNotBlank() && it != " • " }
            val artist = text.drop(1).firstOrNull { it != "Song" && it != "Video" }.orEmpty()
            VideoItem(id = id, title = text.firstOrNull() ?: return@mapNotNull null, channelName = artist, thumbnailUrl = thumb(row))
        }.distinctBy { it.id }.take(50).toList()
    }

    /** Saved playlists as (browseId, title). */
    suspend fun playlists(): List<Pair<String, String>> {
        val root = post("browse", "FEmusic_liked_playlists") ?: return emptyList()
        return rows(root).mapNotNull { row ->
            val id = row.string("browseId")?.takeIf { it.startsWith("VL") } ?: return@mapNotNull null
            id to (row.texts().firstOrNull() ?: return@mapNotNull null)
        }.distinctBy { it.first }.toList()
    }
}
