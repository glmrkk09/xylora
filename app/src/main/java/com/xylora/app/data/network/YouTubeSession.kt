package com.xylora.app.data.network

import com.xylora.app.AppLog
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.net.URLDecoder
import java.security.MessageDigest
import java.util.Locale

/**
 * Identity a signed-in Google cookie actually acts as, read from the music.youtube.com shell
 * (ReChord SessionScope port).
 *
 * A cookie jar can hold several Google accounts and brand channels. The web client resolves which
 * one is meant from its page config and sends `onBehalfOfUser` / `X-Goog-PageId` on every request.
 * Guessing account 0 breaks history and can 401 every request.
 */
class YouTubeSession(
    private val http: CronetClient,
    private val cookies: CookieStore,
    private val clients: ClientsJsonStore
) {
    data class Scope(
        val dataSyncId: String?,
        val pageId: String?,
        val authUser: String,
        val clientVersion: String?,
        val visitorData: String? = null
    )

    @Volatile
    private var scope: Scope? = null

    private val lock = Mutex()

    val dataSyncId: String? get() = scope?.dataSyncId
    val pageId: String? get() = scope?.pageId
    val authUser: String get() = scope?.authUser ?: "0"
    val clientVersion: String? get() = scope?.clientVersion

    fun cookieHeader(): String = cookies.header()

    fun isSignedIn(): Boolean = cookies.header().isNotBlank() && cookies.hasAuth()

    fun clearCookies() {
        cookies.clear()
        scope = null
    }

    fun reset() {
        scope = null
    }

    /**
     * Installs the identity captured from the live music.youtube.com page in the
     * sign-in WebView (ReChord CapturedSession parity). The shell fetch is skipped
     * until the next explicit refresh, so the selected channel is preserved.
     */
    fun installCaptured(captured: CapturedSession) {
        scope = Scope(
            dataSyncId = captured.pageId ?: normalizeDataSyncId(captured.dataSyncId),
            pageId = captured.pageId,
            authUser = captured.authUser?.takeIf { it.isNotBlank() } ?: "0",
            clientVersion = captured.clientVersion,
            visitorData = captured.visitorData
        )
    }

    /** Reads the shell once per cookie/session generation. Fails open. */
    suspend fun ensureScope() {
        val session = cookies.header()
        if (session.isBlank()) {
            scope = null
            return
        }
        if (scope != null) return
        lock.withLock {
            if (scope != null) return
            val active = cookies.header()
            if (active.isBlank() || active != session) return
            val fresh = runCatching { fetchScope(active) }
                .onFailure { AppLog.error("YouTube API", "Could not read session scope", it) }
                .getOrNull() ?: return
            // A login/profile switch while the shell was in flight must not install the old scope.
            if (cookies.header() != active) return
            scope = fresh
            AppLog.error(
                "YouTube API",
                "Session scope: authUser=${fresh.authUser} pageId=${if (fresh.pageId != null) "set" else "none"} " +
                    "dataSyncId=${if (fresh.dataSyncId != null) "set" else "none"} " +
                    "cver=${fresh.clientVersion ?: "default"}"
            )
        }
    }

    suspend fun refreshScope() {
        if (cookies.header().isBlank()) return
        lock.withLock { scope = null }
        ensureScope()
    }

    private suspend fun fetchScope(session: String): Scope? {
        val headers = LinkedHashMap<String, String>()
        headers["User-Agent"] = PlayerClient.WEB_USER_AGENT
        headers["Accept-Language"] = "en-US,en;q=0.9"
        headers["Cookie"] = session
        sapisidFrom(session)?.let { headers["Authorization"] = sapisidHash(it, PlayerClient.MUSIC_ORIGIN) }
        val resp = http.getOnce(
            "https://music.youtube.com/",
            headers = headers,
            timeoutMs = 15_000L,
            withCookies = false,
            handleBan = false
        )
        if (!resp.isSuccessful) {
            AppLog.error("YouTube API", "Session shell HTTP ${resp.code}")
            return null
        }
        val html = resp.text
        val signedIn = CONFIG_LOGGED_IN.find(html)?.groupValues?.getOrNull(1) == "true"
        val clientVersion = CONFIG_CLIENT_VERSION.find(html)?.groupValues?.getOrNull(1)
        val visitor = CONFIG_VISITOR_DATA.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
        if (!signedIn) {
            AppLog.error("YouTube API", "music.youtube.com served a signed-out shell; not scoping requests")
            return clientVersion?.let { Scope(null, null, "0", it) }
        }
        visitor?.let { clients.adoptSessionVisitorData(it) }
        val pageId = CONFIG_PAGE_ID.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() }
        val dataSyncId = pageId ?: normalizeDataSyncId(CONFIG_DATASYNC_ID.find(html)?.groupValues?.getOrNull(1))
        val authUser = CONFIG_SESSION_INDEX.find(html)?.groupValues?.getOrNull(1)?.takeIf { it.isNotBlank() } ?: "0"
        return Scope(dataSyncId, pageId, authUser, clientVersion, visitor)
    }

    companion object {
        private val SAPISID_NAMES = listOf("SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID")

        private val CONFIG_LOGGED_IN = Regex("\"LOGGED_IN\"\\s*:\\s*(true|false)")
        private val CONFIG_DATASYNC_ID = Regex("\"DATASYNC_ID\"\\s*:\\s*\"([^\"]+)\"")
        private val CONFIG_PAGE_ID = Regex("\"DELEGATED_SESSION_ID\"\\s*:\\s*\"([^\"]+)\"")
        private val CONFIG_SESSION_INDEX = Regex("\"SESSION_INDEX\"\\s*:\\s*\"?(\\d+)")
        private val CONFIG_VISITOR_DATA = Regex("\"VISITOR_DATA\"\\s*:\\s*\"([^\"]+)\"")
        private val CONFIG_CLIENT_VERSION = Regex("\"INNERTUBE_CLIENT_VERSION\"\\s*:\\s*\"([^\"]+)\"")

        fun normalizeDataSyncIdPublic(raw: String?): String? = normalizeDataSyncId(raw)

        fun normalizeDataSyncId(raw: String?): String? {
            val value = raw?.takeIf { it.isNotBlank() } ?: return null
            if (!value.contains("||")) return value
            return value.substringAfter("||").takeIf { it.isNotBlank() }
                ?: value.substringBefore("||").takeIf { it.isNotBlank() }
        }

        fun sapisidFrom(cookieHeader: String): String? {
            val jar = cookieHeader.split(';')
                .mapNotNull { entry ->
                    val name = entry.substringBefore('=').trim()
                    val value = entry.substringAfter('=', "").trim()
                    if (name.isEmpty() || value.isEmpty()) null else name to value
                }
                .toMap()
            return SAPISID_NAMES.firstNotNullOfOrNull { jar[it] }
        }

        fun sapisidHash(sapisid: String, origin: String): String {
            val timestamp = System.currentTimeMillis() / 1000
            val digest = MessageDigest.getInstance("SHA-1")
                .digest("$timestamp $sapisid $origin".toByteArray())
                .joinToString("") { "%02x".format(Locale.ROOT, it) }
            return "SAPISIDHASH ${timestamp}_$digest"
        }

        fun decodeVisitorId(visitorData: String): String =
            runCatching { URLDecoder.decode(visitorData.replace("+", "%2B"), "UTF-8") }.getOrDefault(visitorData)
    }
}
