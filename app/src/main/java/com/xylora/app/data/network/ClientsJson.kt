package com.xylora.app.data.network

import com.xylora.app.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.util.concurrent.atomic.AtomicInteger

@Serializable
data class ClientEntry(
    val name: String,
    val version: String = "2.0",
    val clientNameId: Int = 0,
    val userAgent: String = "",
    val requiresPotoken: Boolean = false,
    val priority: Int = 10,
    val androidSdkVersion: Int? = null,
    val osName: String? = null,
    val osVersion: String? = null,
    val deviceMake: String? = null,
    val deviceModel: String? = null,
    val loginSupported: Boolean? = null,
    val loginRequired: Boolean = false,
    val useSignatureTimestamp: Boolean? = null,
    val embedded: Boolean = false,
    val useWebPoTokens: Boolean = false,
    val requirePoToken: Boolean = false,
    val poTokenVisitorBound: Boolean = false,
    val includeUserAgentInContext: Boolean? = null,
    val useMusicPlayerEndpoint: Boolean? = null,
    val platform: String? = null
) {
    val clientNumber: Int
        get() = when {
            clientNameId > 0 -> clientNameId
            name == "TVHTML5_SIMPLY_EMBEDDED_PLAYER" -> 85
            name == "TVHTML5_SIMPLY" -> 75
            name.startsWith("TVHTML5") -> 7
            name == "ANDROID_VR" || name.startsWith("ANDROID_VR_") -> 28
            name == "ANDROID_MUSIC" -> 21
            name == "ANDROID_CREATOR" -> 14
            name.startsWith("ANDROID") -> 3
            name == "IOS_MUSIC" -> 26
            name.startsWith("IOS") -> 5
            name == "WEB_REMIX" -> 67
            name == "WEB_CREATOR" -> 62
            name == "WEB_KIDS" -> 76
            name == "WEB_EMBEDDED_PLAYER" -> 56
            name == "MWEB" -> 2
            name == "VISIONOS" -> 101
            name.startsWith("WEB") -> 1
            else -> 1
        }

    val effectiveUserAgent: String
        get() = userAgent.ifBlank {
            when {
                name.startsWith("ANDROID_VR") ->
                    "com.google.android.apps.youtube.vr.oculus/$version (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
                name == "ANDROID_MUSIC" ->
                    "com.google.android.apps.youtube.music/$version (Linux; U; Android 11) gzip"
                name.startsWith("ANDROID") ->
                    "com.google.android.youtube/$version (Linux; U; Android 11) gzip"
                name.startsWith("IOS") ->
                    "com.google.ios.youtube/$version (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
                webLike ->
                    PlayerClient.WEB_USER_AGENT
                name.startsWith("TVHTML5") ->
                    PlayerClient.COBALT_USER_AGENT
                name == "VISIONOS" ->
                    "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
                else -> PlayerClient.COBALT_USER_AGENT
            }
        }

    private val webLike: Boolean
        get() = name == "WEB" || name == "WEB_REMIX" || name == "WEB_CREATOR" ||
            name == "WEB_EMBEDDED_PLAYER" || name == "WEB_KIDS" || name == "MWEB" ||
            name.startsWith("TVHTML5")

    val isLoginSupported: Boolean
        get() = loginSupported ?: (
            name == "WEB_REMIX" || name == "WEB_CREATOR" || name == "WEB" ||
                name == "WEB_EMBEDDED_PLAYER" || name == "MWEB" || name == "TVHTML5" ||
                name == "ANDROID_CREATOR"
            )

    val isLoginRequired: Boolean
        get() = loginRequired || name == "WEB_CREATOR" || name == "ANDROID_CREATOR"

    val usesSignatureTimestamp: Boolean
        get() = useSignatureTimestamp ?: webLike

    val isEmbedded: Boolean
        get() = embedded || name.contains("EMBEDDED")

    val usesWebPoTokens: Boolean
        get() = useWebPoTokens || requiresPotoken || requirePoToken || webLike

    val requiresWebPoToken: Boolean
        get() = requirePoToken || requiresPotoken || name.startsWith("TVHTML5_SIMPLY")

    val needsVisitorBoundPlayerToken: Boolean
        get() = poTokenVisitorBound || name.startsWith("TVHTML5_SIMPLY")

    val hasUserAgentInContext: Boolean
        get() = includeUserAgentInContext ?: (
            name == "TVHTML5" || name.startsWith("ANDROID") || name.startsWith("IOS") ||
                name == "MWEB" || name == "WEB_EMBEDDED_PLAYER"
            )

    val musicPlayerEndpoint: Boolean
        get() = useMusicPlayerEndpoint ?: (
            name == "VISIONOS" || name.startsWith("ANDROID_VR") ||
                (name.startsWith("TVHTML5_SIMPLY") && !name.contains("EMBEDDED"))
            )

    val sdkVersion: Int
        get() = androidSdkVersion ?: when {
            name.startsWith("ANDROID_VR") -> 32
            name.startsWith("ANDROID") -> 30
            else -> 0
        }

    val os: String
        get() = osName ?: when {
            name.startsWith("ANDROID") -> "Android"
            name.startsWith("IOS") -> "iPhone"
            name == "VISIONOS" -> "visionOS"
            name.startsWith("TV") -> "Tizen"
            else -> "Android"
        }

    val osVer: String
        get() = osVersion ?: when {
            name.startsWith("ANDROID_VR") -> "12L"
            name.startsWith("ANDROID") -> "11"
            name.startsWith("IOS") -> "18.3.2.22D82"
            name == "VISIONOS" -> "26.5.23O471"
            else -> "7.0"
        }

    val make: String
        get() = deviceMake ?: when {
            name.startsWith("ANDROID_VR") -> "Oculus"
            name.startsWith("IOS") || name == "VISIONOS" -> "Apple"
            else -> "Google"
        }

    val model: String
        get() = deviceModel ?: when {
            name.startsWith("ANDROID_VR") -> "Quest 3"
            name.startsWith("IOS") -> "iPhone16,2"
            name == "VISIONOS" -> "RealityDevice17,1"
            name.startsWith("TV") -> "SmartTV"
            else -> "Pixel 7"
        }
}

@Serializable
data class ClientsJson(
    val updated: String = "",
    val clients: List<ClientEntry> = emptyList()
) {
    fun usable(): List<ClientEntry> = clients
        .filter { it.name.isNotBlank() && (!it.requiresPotoken || it.usesWebPoTokens) }
        .sortedBy { it.priority }
}

object DefaultClients {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    const val DEFAULT_COBALT_UA =
        "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/25.lts.30.1034943-gold " +
            "(unlike Gecko), Unknown_TV_Unknown_0/Unknown (Unknown, Unknown)"

    val list: ClientsJson = ClientsJson(
        updated = "2026-12-29",
        clients = listOf(
            ClientEntry(
                name = "WEB_REMIX",
                version = "1.20260707.12.00",
                clientNameId = 67,
                userAgent = PlayerClient.WEB_USER_AGENT,
                priority = 1,
                loginSupported = true,
                loginRequired = false,
                useSignatureTimestamp = true,
                embedded = false,
                useWebPoTokens = true,
                requirePoToken = false,
                poTokenVisitorBound = false,
                includeUserAgentInContext = false,
                useMusicPlayerEndpoint = false
            ),
            ClientEntry(
                name = "TVHTML5",
                version = "7.20260707.07.00",
                clientNameId = 7,
                userAgent = DEFAULT_COBALT_UA,
                priority = 2,
                loginSupported = true,
                useSignatureTimestamp = true,
                useWebPoTokens = true,
                includeUserAgentInContext = true
            ),
            ClientEntry(
                name = "WEB_CREATOR",
                version = "1.20260708.06.00",
                clientNameId = 62,
                userAgent = PlayerClient.WEB_USER_AGENT,
                priority = 3,
                loginSupported = true,
                loginRequired = true,
                useSignatureTimestamp = true,
                useWebPoTokens = true
            ),
            ClientEntry(
                name = "TVHTML5_SIMPLY",
                version = "1.0",
                clientNameId = 75,
                userAgent = DEFAULT_COBALT_UA,
                priority = 4,
                loginSupported = false,
                loginRequired = false,
                useSignatureTimestamp = true,
                useWebPoTokens = true,
                requirePoToken = true,
                poTokenVisitorBound = true,
                includeUserAgentInContext = false,
                useMusicPlayerEndpoint = true
            ),
            ClientEntry(
                name = "VISIONOS",
                version = "1.02",
                clientNameId = 101,
                userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15",
                priority = 5,
                osName = "visionOS",
                osVersion = "26.5.23O471",
                deviceMake = "Apple",
                deviceModel = "RealityDevice17,1",
                loginSupported = false,
                useSignatureTimestamp = false,
                useMusicPlayerEndpoint = true
            ),
            ClientEntry(
                name = "ANDROID_VR",
                version = "1.65.10",
                clientNameId = 28,
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                priority = 6,
                androidSdkVersion = 32,
                osName = "Android",
                osVersion = "12L",
                deviceMake = "Oculus",
                deviceModel = "Quest 3",
                loginSupported = false,
                useSignatureTimestamp = false,
                includeUserAgentInContext = true,
                useMusicPlayerEndpoint = true
            ),
            ClientEntry(
                name = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
                version = "2.0",
                clientNameId = 85,
                userAgent = DEFAULT_COBALT_UA,
                priority = 7,
                loginSupported = false,
                useSignatureTimestamp = true,
                embedded = true,
                useWebPoTokens = true,
                requirePoToken = true,
                poTokenVisitorBound = true,
                useMusicPlayerEndpoint = false
            ),
            ClientEntry(
                name = "WEB",
                version = "2.20260708.00.00",
                clientNameId = 1,
                userAgent = PlayerClient.WEB_USER_AGENT,
                priority = 8,
                loginSupported = true,
                useSignatureTimestamp = true,
                useWebPoTokens = true
            ),
            ClientEntry(
                name = "MWEB",
                version = "2.20260708.05.00",
                clientNameId = 2,
                userAgent = "Mozilla/5.0 (iPad; CPU OS 16_7_10 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/16.6 Mobile/15E148 Safari/604.1,gzip(gfe)",
                priority = 9,
                loginSupported = true,
                useSignatureTimestamp = true,
                useWebPoTokens = true,
                includeUserAgentInContext = true
            ),
            ClientEntry(
                name = "IOS",
                version = "21.26.4",
                clientNameId = 5,
                userAgent = "com.google.ios.youtube/21.26.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
                priority = 10,
                osName = "iPhone",
                osVersion = "18.3.2.22D82",
                deviceMake = "Apple",
                deviceModel = "iPhone16,2",
                loginSupported = false,
                includeUserAgentInContext = true
            ),
            ClientEntry(
                name = "ANDROID",
                version = "21.26.364",
                clientNameId = 3,
                userAgent = "com.google.android.youtube/21.26.364 (Linux; U; Android 11) gzip",
                priority = 11,
                androidSdkVersion = 30,
                osName = "Android",
                osVersion = "11",
                loginSupported = false,
                includeUserAgentInContext = true
            ),
            ClientEntry(
                name = "ANDROID_MUSIC",
                version = "5.34.51",
                clientNameId = 21,
                userAgent = "com.google.android.apps.youtube.music/5.34.51 (Linux; U; Android 11) gzip",
                priority = 12,
                androidSdkVersion = 30,
                osName = "Android",
                osVersion = "11",
                loginSupported = false,
                includeUserAgentInContext = true
            )
        )
    )

    fun parse(raw: String): ClientsJson? = try {
        val parsed = json.decodeFromString(ClientsJson.serializer(), raw)
        if (parsed.clients.isEmpty()) null else parsed
    } catch (_: Throwable) {
        null
    }
}

class ClientsJsonStore(
    private val http: CronetClient,
    private val prefs: com.xylora.app.data.prefs.AppPreferences,
    private val baseUrl: String,
    private val assetLoader: (() -> String?)? = null
) {
    @Volatile private var memory: ClientsJson? = null
    private val loadLock = Mutex()
    private val visitorLock = Mutex()

    @Volatile var activeUserAgent: String = DefaultClients.list.clients.first().effectiveUserAgent
        private set

    @Volatile var visitorData: String = ""
        private set

    @Volatile private var visitorDataSessionBound: Boolean = false

    @Volatile var poToken: String = ""
        private set

    @Volatile var lastRefreshError: String? = null
        private set

    private val epoch = AtomicInteger(0)

    fun sessionEpoch(): Int = epoch.get()
    fun bumpSessionEpoch(): Int = epoch.incrementAndGet()

    suspend fun load(): ClientsJson {
        memory?.let { return it }
        return loadLock.withLock {
            memory?.let { return@withLock it }
            val cached = prefs.cachedClientsJson()
            val cachedParsed = cached?.let { DefaultClients.parse(it) }?.takeIf { accepts(it) }
            val assetParsed = assetLoader?.invoke()?.let { DefaultClients.parse(it) }?.takeIf { accepts(it) }
            // Newest wins, so an app update is not hidden by an old cache (ties keep the cache).
            val parsed = listOfNotNull(cachedParsed, assetParsed).maxByOrNull { it.updated }
                ?: DefaultClients.list
            memory = parsed
            parsed.usable().firstOrNull()?.let { activeUserAgent = it.effectiveUserAgent }
            visitorData = prefs.getRaw("visitor_data") ?: ""
            visitorDataSessionBound = prefs.getBoolean("visitor_bound", false)
            poToken = prefs.getRaw("po_token") ?: ""
            parsed
        }
    }

    private fun accepts(json: ClientsJson): Boolean =
        json.clients.any { it.name == "WEB_REMIX" && it.version.isNotBlank() }

    suspend fun clients(): List<ClientEntry> {
        val list = load()
        // Skip broken or repeated entries so a resolve never tries the same client twice.
        val all = list.clients
            .filter { it.name.isNotBlank() && it.version.isNotBlank() }
            .sortedBy { it.priority }
            .distinctBy { it.name to it.version }
        return all.ifEmpty { DefaultClients.list.usable() }
    }

    suspend fun setPoToken(value: String) {
        poToken = value.trim()
        prefs.putRaw("po_token", poToken)
    }

    /** One retry for transient network errors; cancellation passes straight through. */
    private suspend fun <T> retryOnce(block: suspend () -> T): T = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        delay(750L)
        block()
    }

    suspend fun refresh(): Boolean {
        return try {
            val response = retryOnce { http.getOnce("$baseUrl/clients.json", timeoutMs = 15_000L) }
            if (!response.isSuccessful) {
                lastRefreshError = "HTTP ${response.code}"
                AppLog.error("Updates", "clients.json: HTTP ${response.code}")
                return false
            }
            val parsed = DefaultClients.parse(response.text)
            if (parsed == null || !accepts(parsed)) {
                lastRefreshError = "Invalid clients.json"
                AppLog.error("Updates", "clients.json is invalid or missing WEB_REMIX")
                return false
            }
            memory = parsed
            parsed.usable().firstOrNull()?.let { activeUserAgent = it.effectiveUserAgent }
            prefs.setCachedClientsJson(response.text, System.currentTimeMillis())
            lastRefreshError = null
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            lastRefreshError = e.message ?: "Network error"
            AppLog.error("Updates", "Could not refresh clients.json", e)
            false
        }
    }

    suspend fun fetchRemote(): ClientsJson? = try {
        val response = http.getOnce("$baseUrl/clients.json?t=${System.currentTimeMillis()}", timeoutMs = 15_000L)
        if (response.isSuccessful) DefaultClients.parse(response.text) else null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        AppLog.error("Tools", "Could not check clients.json", e)
        null
    }

    suspend fun setVisitorData(value: String) {
        load()
        if (value.isBlank() || value == visitorData) return
        visitorLock.withLock {
            if (visitorDataSessionBound && visitorData.isNotBlank()) return@withLock
            if (value != visitorData) {
                visitorData = value
                prefs.putRaw("visitor_data", value)
            }
        }
    }

    suspend fun adoptSessionVisitorData(value: String) {
        if (value.isBlank()) return
        load()
        visitorLock.withLock {
            if (value != visitorData) {
                visitorData = value
                prefs.putRaw("visitor_data", value)
            }
            visitorDataSessionBound = true
            prefs.putBoolean("visitor_bound", true)
        }
    }

    suspend fun clearVisitorData() {
        load()
        visitorLock.withLock {
            visitorData = ""
            visitorDataSessionBound = false
            prefs.putRaw("visitor_data", "")
            prefs.putBoolean("visitor_bound", false)
        }
    }

    suspend fun ensureVisitorData(refresh: Boolean = false): String {
        load()
        if (!refresh && visitorData.isNotBlank()) return visitorData
        return visitorLock.withLock {
            if (!refresh && visitorData.isNotBlank()) return@withLock visitorData
            val minted = fetchVisitorData()
            if (!minted.isNullOrBlank()) {
                if (refresh || !visitorDataSessionBound) {
                    visitorData = minted
                    visitorDataSessionBound = false
                    prefs.putRaw("visitor_data", minted)
                    prefs.putBoolean("visitor_bound", false)
                    AppLog.error("YouTube API", "VisitorData ${if (refresh) "refreshed" else "minted"}")
                }
            }
            visitorData
        }
    }

    private suspend fun fetchVisitorData(): String? {
        val endpoints = listOf(
            "https://www.youtube.com/sw.js_data",
            "https://music.youtube.com/sw.js_data",
            "https://www.youtube.com/?hl=en"
        )
        val headers = mapOf(
            "Accept-Language" to "en-US,en;q=0.9",
            "User-Agent" to PlayerClient.WEB_USER_AGENT
        )
        for (url in endpoints) {
            val value = try {
                val resp = http.getOnce(url, headers = headers, timeoutMs = 12_000L, withCookies = false)
                if (resp.isSuccessful) extractVisitorData(resp.text) else null
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (!value.isNullOrBlank()) return value
        }
        return null
    }

    private fun extractVisitorData(body: String): String? {
        VISITOR_DATA_RE.find(body)?.value?.let { return it }
        val start = body.indexOf('[')
        if (start >= 0) {
            val slice = body.substring(start)
            val parsed = Innertube.parse(slice)
            parsed?.let { findVisitorDataDeep(it) }?.let { return it }
        }
        return null
    }

    private fun findVisitorDataDeep(element: JsonElement): String? {
        return when (element) {
            is JsonArray -> element.firstNotNullOfOrNull { findVisitorDataDeep(it) }
            is JsonObject -> element.values.firstNotNullOfOrNull { findVisitorDataDeep(it) }
            is JsonPrimitive -> element.contentOrNull?.takeIf { VISITOR_DATA_RE.matches(it) }
            else -> null
        }
    }

    private companion object {
        val VISITOR_DATA_RE = Regex("""Cg[A-Za-z0-9_%-]{40,}""")
    }

    fun headersFor(client: ClientEntry): Map<String, String> = mapOf(
        "User-Agent" to client.effectiveUserAgent,
        "Accept-Language" to "en-US,en;q=0.9",
        "X-YouTube-Client-Name" to client.clientNumber.toString(),
        "X-YouTube-Client-Version" to client.version
    )
}