package com.xylora.app.data.network

import android.content.Context
import com.xylora.app.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap

class PoTokenException(message: String) : Exception(message)
class BadWebViewException(message: String) : Exception(message)

data class PoTokenResult(
    /** Visitor-bound token, sent as `serviceIntegrityDimensions.poToken` in the player req. */
    val playerRequestToken: String,
    /** Video-bound token, appended as `pot=` on media URLs. */
    val streamingDataToken: String,
    val visitorData: String = ""
)

/** One loaded BotGuard page that mints PoTokens until it expires or dies. */
interface PoTokenMinter {
    val isExpired: Boolean
    val isDead: Boolean
    suspend fun generatePoToken(identifier: String): String
    fun close()
}

/**
 * BotGuard PoTokens for YouTube's web clients, minted in a WebView page (ReChord
 * PoTokenGenerator port).
 *
 * Keeps one loaded page per session (decoded visitorData): the visitor-bound streaming
 * token is minted once when the page is made, and each video's media token is minted from
 * the same page and cached briefly. Expired/dead/other-session pages are replaced; a mint
 * that fails on an old page gets one retry on a fresh one. A bad WebView implementation
 * disables WEB_BOTGUARD for the process instead of retrying every request.
 */
class PoTokenGenerator(
    context: Context,
    private val http: CronetClient
) {
    private val appContext = context.applicationContext

    @Volatile
    private var webViewBadImpl = false

    private val lock = Mutex()
    private var sessionId: String? = null
    private var streamingPot: String? = null
    private var generator: PoTokenMinter? = null

    private data class CachedToken(val token: String, val atMs: Long)

    private val videoTokens = ConcurrentHashMap<String, CachedToken>()

    fun isWebViewDisabled(): Boolean = webViewBadImpl

    /** True when this platform can still mint web PoTokens. */
    fun isAvailable(): Boolean = !webViewBadImpl

    /**
     * Returns (playerRequestToken = visitor-bound, streamingDataToken = video-bound), or
     * null when minting fails — the caller then walks on without a token.
     */
    suspend fun getWebClientPoToken(videoId: String, visitorData: String): PoTokenResult? {
        val decodedSession = decodeSessionId(visitorData).ifBlank { return null }
        if (webViewBadImpl) return null
        return try {
            withTimeout(POTOKEN_TIMEOUT_MS) {
                getWebClientPoToken(videoId, decodedSession, forceRecreate = false)
            }
        } catch (e: TimeoutCancellationException) {
            AppLog.error("PoToken", "poToken generation timed out after ${POTOKEN_TIMEOUT_MS}ms")
            clearGenerator()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: BadWebViewException) {
            AppLog.error("PoToken", "WebView unavailable; disabling PoToken minting for this process")
            webViewBadImpl = true
            clearGenerator()
            null
        } catch (e: Throwable) {
            AppLog.error("PoToken", "PO token generation failed: ${e.message}")
            null
        }
    }

    fun reset() {
        videoTokens.clear()
    }

    suspend fun close() {
        videoTokens.clear()
        clearGenerator()
    }

    private suspend fun clearGenerator() {
        lock.withLock {
            runCatching { generator?.close() }
                .onFailure { AppLog.error("PoToken", "WebView cleanup failed", it) }
            generator = null
            streamingPot = null
            sessionId = null
        }
    }

    private suspend fun getWebClientPoToken(
        videoId: String,
        session: String,
        forceRecreate: Boolean
    ): PoTokenResult {
        val active = currentSessionId()
        if (active != null && active != session) videoTokens.clear()

        val minted = lock.withLock {
            val current = generator
            val recreate = forceRecreate || current == null || current.isExpired || current.isDead ||
                sessionId != session || streamingPot.isNullOrBlank()
            if (recreate) {
                runCatching { current?.close() }
                generator = null
                streamingPot = null
                sessionId = null
                val fresh = createMinter()
                val pot = try {
                    fresh.generatePoToken(session)
                } catch (t: Throwable) {
                    runCatching { fresh.close() }
                    throw t
                }
                generator = fresh
                streamingPot = pot
                sessionId = session
                AppLog.error("PoToken", "Visitor-bound streaming token minted")
            }
            Triple(generator!!, streamingPot!!, recreate)
        }
        val (minter, requestToken, recreated) = minted

        val cacheKey = "$session:$videoId"
        val now = System.currentTimeMillis()
        videoTokens[cacheKey]?.takeIf { now - it.atMs < VIDEO_TOKEN_TTL_MS }?.let {
            return PoTokenResult(
                playerRequestToken = requestToken,
                streamingDataToken = it.token,
                visitorData = ""
            )
        }

        val mediaToken = try {
            minter.generatePoToken(videoId)
        } catch (t: Throwable) {
            if (recreated) throw t
            AppLog.error("PoToken", "poToken mint failed; recreating WebView")
            return getWebClientPoToken(videoId, session, forceRecreate = true)
        }
        if (videoTokens.size > 64) videoTokens.clear()
        videoTokens[cacheKey] = CachedToken(mediaToken, now)
        return PoTokenResult(
            playerRequestToken = requestToken,
            streamingDataToken = mediaToken,
            visitorData = ""
        )
    }

    private fun currentSessionId(): String? = sessionId

    private suspend fun createMinter(): PoTokenMinter =
        PoTokenWebView.getNewPoTokenGenerator(appContext) { http.activeClient() }

    companion object {
        private const val POTOKEN_TIMEOUT_MS = 8_000L
        private const val VIDEO_TOKEN_TTL_MS = 120_000L

        /** InnerTubeX decodes percent-encoded visitorData before using it as a BotGuard identifier. */
        fun decodeSessionId(visitorData: String): String =
            ConnectivityHelper.decodeVisitorId(visitorData)
    }
}

private object ConnectivityHelper {
    fun decodeVisitorId(visitorData: String): String = YouTubeSession.decodeVisitorId(visitorData)
}
