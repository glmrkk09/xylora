package com.xylora.app.data.network

import com.xylora.app.AppLog
import com.xylora.app.data.prefs.AppPreferences
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class ServersJson(
    val updated: String = "",
    val piped: List<String> = emptyList()
)

class ServerListStore(
    private val http: CronetClient,
    private val prefs: AppPreferences,
    private val baseUrl: String
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    @Volatile
    var current: ServersJson = ServersJson(piped = PipedSource.DEFAULT_INSTANCES)
        private set

    suspend fun load(): ServersJson {
        prefs.getRaw(KEY)?.let { parse(it) }?.let { current = it }
        return current
    }

    suspend fun fetchRemote(): Pair<String, ServersJson>? = try {
        val response = http.getOnce("$baseUrl/servers.json?t=${System.currentTimeMillis()}", timeoutMs = 15_000L)
        if (response.isSuccessful) parse(response.text)?.let { response.text to it } else null
    } catch (e: Exception) {
        AppLog.error("Tools", "Could not check servers.json", e)
        null
    }

    suspend fun refresh(): Boolean {
        val (raw, parsed) = fetchRemote() ?: return false
        prefs.putRaw(KEY, raw)
        current = parsed
        return true
    }

    /** Refreshes the Piped API host list from TeamPiped's maintained public-instances table. */
    suspend fun refreshLive(): Boolean {
        return try {
            val url = "https://raw.githubusercontent.com/TeamPiped/documentation/main/content/docs/public-instances/index.md"
            val resp = http.getOnce(url, timeoutMs = 15_000L)
            if (!resp.isSuccessful) return false
            val live = resp.text.lineSequence()
                .filter { it.contains("|") }
                .mapNotNull { Regex("\\|\\s*(https://[^\\s|]+)\\s*\\|").find(it)?.groupValues?.getOrNull(1) }
                .filter { !it.contains("piped.video") }
                .distinct()
                .toList()
            if (live.isEmpty()) return false
            val primary = PipedSource.DEFAULT_INSTANCES.first()
            val preferred = listOf(primary) + live.filter { it != primary }
            val parsed = ServersJson(updated = "live", piped = preferred.take(20))
            prefs.putRaw(KEY, json.encodeToString(ServersJson.serializer(), parsed))
            current = parsed
            true
        } catch (e: Exception) {
            AppLog.error("Tools", "Could not refresh Piped instances", e)
            false
        }
    }

    private fun parse(raw: String): ServersJson? = runCatching {
        val parsed = json.decodeFromString(ServersJson.serializer(), raw)
        parsed.copy(piped = parsed.piped.filter { it.startsWith("https://") }).takeIf { it.piped.isNotEmpty() }
    }.getOrNull()

    private companion object {
        const val KEY = "servers_json"
    }
}
