package com.xylora.app.data.network

import android.content.Context
import android.webkit.WebView
import com.xylora.app.AppLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class PoTokenException(message: String) : Exception(message)
class BadWebViewException(message: String) : Exception(message)

data class PoTokenResult(
    val playerRequestToken: String,
    val streamingDataToken: String,
    val visitorData: String = ""
)

interface PoTokenMinter {
    val isExpired: Boolean
    val isDead: Boolean
    suspend fun generatePoToken(identifier: String): String
    fun close()
}

class PoTokenGenerator(
    context: Context,
    private val http: CronetClient
) {
    private val appContext = context.applicationContext

    @Volatile private var webViewBadUntilMs: Long = 0L

    private val lock = Mutex()
    private val sessionLock = Any()

    private data class SessionState(
        val rawVisitorData: String,
        val decodedSessionId: String,
        val streamingPot: String,
        val minter: PoTokenMinter,
        val createdAtMs: Long,
        val epoch: Long
    )

    private val consecutiveFailures = AtomicInteger(0)
    private val breakerTrips = AtomicInteger(0)

    @Volatile private var state: SessionState? = null

    private data class CachedToken(val token: String, val atMs: Long)
    private val videoTokens = ConcurrentHashMap<String, CachedToken>()

    private val sessionEpoch = AtomicLong(0L)

    fun isWebViewDisabled(): Boolean = System.currentTimeMillis() < webViewBadUntilMs

    fun isAvailable(): Boolean {
        if (isWebViewDisabled()) return false
        // Safe on any thread: asks for the provider without creating a WebView.
        return runCatching {
            WebView.getCurrentWebViewPackage() != null
        }.getOrElse {
            AppLog.error("PoToken", "WebView unavailable on this device: ${it.message}")
            markWebViewBad()
            false
        }
    }

    suspend fun getWebClientPoToken(videoId: String, visitorData: String): PoTokenResult? {
        if (visitorData.isBlank()) return null
        if (isWebViewDisabled()) return null
        val decoded = runCatching { decodeSessionId(visitorData) }.getOrNull().orEmpty()
        if (decoded.isBlank()) return null

        return try {
            withTimeout(POTOKEN_TIMEOUT_MS) {
                attempt(videoId, visitorData, decoded, allowRecreate = true)
            }.also { if (it != null) {
                    consecutiveFailures.set(0)
                    breakerTrips.set(0)
                } else noteFailure() }
        } catch (e: TimeoutCancellationException) {
            AppLog.error("PoToken", "timed out after ${POTOKEN_TIMEOUT_MS}ms")
            teardown(reason = "timeout")
            noteFailure()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: BadWebViewException) {
            AppLog.error("PoToken", "WebView unavailable; cooling down 60s")
            markWebViewBad()
            teardown(reason = "bad-webview")
            null
        } catch (e: Throwable) {
            AppLog.error("PoToken", "generation failed: ${e.message}")
            noteFailure()
            null
        }
    }

    fun reset() {
        videoTokens.clear()
    }

    suspend fun close() {
        videoTokens.clear()
        teardown(reason = "close")
    }

    private suspend fun attempt(
        videoId: String,
        rawVisitor: String,
        decoded: String,
        allowRecreate: Boolean
    ): PoTokenResult? {
        val snap = ensureSession(rawVisitor, decoded)

        val cacheKey = "${snap.epoch}|$videoId"
        val now = System.currentTimeMillis()

        videoTokens[cacheKey]?.let { cached ->
            if (now - cached.atMs <= VIDEO_TOKEN_TTL_MS && cached.token.isNotBlank()) {
                return PoTokenResult(
                    playerRequestToken = snap.streamingPot,
                    streamingDataToken = cached.token
                )
            } else {
                videoTokens.remove(cacheKey)
            }
        }

        val mediaToken = try {
            snap.minter.generatePoToken(videoId).takeIf { it.isNotBlank() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.error("PoToken", "media mint failed: ${e.message}")
            null
        }

        if (mediaToken.isNullOrBlank()) {
            if (allowRecreate) {
                AppLog.error("PoToken", "media token mint returned blank; recreating session")
                teardown(reason = "blank-token", expectedEpoch = snap.epoch)
                return attempt(videoId, rawVisitor, decoded, allowRecreate = false)
            }
            return null
        }

        if (videoTokens.size > MAX_VIDEO_TOKENS) {
            pruneVideoTokens(now)
        }
        videoTokens[cacheKey] = CachedToken(mediaToken, now)

        return PoTokenResult(
            playerRequestToken = snap.streamingPot,
            streamingDataToken = mediaToken
        )
    }

    private suspend fun ensureSession(rawVisitor: String, decoded: String): SessionState {
        state?.takeIf {
            it.rawVisitorData == rawVisitor &&
                it.decodedSessionId == decoded &&
                !it.minter.isDead &&
                !it.minter.isExpired &&
                it.streamingPot.isNotBlank() &&
                    System.currentTimeMillis() - it.createdAtMs < SESSION_MAX_AGE_MS
        }?.let { return it }

        return lock.withLock {
            state?.takeIf {
                it.rawVisitorData == rawVisitor &&
                    it.decodedSessionId == decoded &&
                    !it.minter.isDead &&
                    !it.minter.isExpired &&
                    it.streamingPot.isNotBlank() &&
                    System.currentTimeMillis() - it.createdAtMs < SESSION_MAX_AGE_MS
            }?.let { return@withLock it }

            val old = state
            state = null
            old?.let { runCatching { it.minter.close() } }

            val (fresh, pot) = try {
                buildSession(decoded)
            } catch (e: CancellationException) {
                throw e
            } catch (e: BadWebViewException) {
                throw e
            } catch (e: Exception) {
                AppLog.error("PoToken", "session build failed, retrying once: ${e.message}")
                buildSession(decoded)
            }

            val next = SessionState(
                rawVisitorData = rawVisitor,
                decodedSessionId = decoded,
                streamingPot = pot,
                minter = fresh,
                createdAtMs = System.currentTimeMillis(),
                epoch = sessionEpoch.incrementAndGet()
            )
            state = next
            videoTokens.clear()
            AppLog.error("PoToken", "session created (epoch=${sessionEpoch.get()})")
            next
        }
    }

    private suspend fun buildSession(decoded: String): Pair<PoTokenMinter, String> {
        val minter = createMinterOrThrow()
        return try {
            val pot = minter.generatePoToken(decoded)
            if (pot.isBlank()) throw PoTokenException("empty streaming pot")
            minter to pot
        } catch (t: Throwable) {
            runCatching { minter.close() }
            throw t
        }
    }

    private suspend fun teardown(reason: String, expectedEpoch: Long? = null) {
        lock.withLock {
            if (expectedEpoch != null && expectedEpoch != sessionEpoch.get()) return@withLock
            val old = state
            state = null
            videoTokens.clear()
            old?.let { runCatching { it.minter.close() } }
            sessionEpoch.incrementAndGet()
            AppLog.error("PoToken", "session torn down ($reason)")
        }
    }

    private suspend fun createMinterOrThrow(): PoTokenMinter {
        return try {
            PoTokenWebView.getNewPoTokenGenerator(appContext) { http.activeClient() }
        } catch (t: Throwable) {
            if (isWebViewHint(t)) throw BadWebViewException(t.message ?: "bad WebView")
            throw t
        }
    }

    private fun isWebViewHint(t: Throwable): Boolean {
        val msg = t.message?.lowercase().orEmpty()
        return "webview" in msg || "chromium" in msg || "unsupported" in msg
    }

    /** Circuit breaker: after repeated failures, stop costing every resolve a timeout. */
    private fun noteFailure() {
        if (consecutiveFailures.incrementAndGet() >= 3) {
            consecutiveFailures.set(0)
            val step = breakerTrips.getAndIncrement().coerceAtMost(4)
            markWebViewBad(WEBVIEW_BAD_COOLDOWN_MS shl step)
        }
    }

    private fun markWebViewBad(cooldownMs: Long = WEBVIEW_BAD_COOLDOWN_MS) {
        webViewBadUntilMs = System.currentTimeMillis() + cooldownMs
    }

    private fun pruneVideoTokens(now: Long) {
        val iter = videoTokens.entries.iterator()
        var removed = 0
        while (iter.hasNext()) {
            val e = iter.next()
            if (now - e.value.atMs > VIDEO_TOKEN_TTL_MS) {
                iter.remove()
                removed++
            }
        }
        if (removed == 0) {
            videoTokens.keys.take(videoTokens.size - MAX_VIDEO_TOKENS / 2)
                .forEach { videoTokens.remove(it) }
        }
    }

    companion object {
        private const val POTOKEN_TIMEOUT_MS = 8_000L
        private const val VIDEO_TOKEN_TTL_MS = 120_000L
        private const val MAX_VIDEO_TOKENS = 64
        private const val SESSION_MAX_AGE_MS = 6L * 60 * 60 * 1000
        private const val WEBVIEW_BAD_COOLDOWN_MS = 60_000L

        fun decodeSessionId(visitorData: String): String =
            ConnectivityHelper.decodeVisitorId(visitorData)
    }
}

private object ConnectivityHelper {
    fun decodeVisitorId(visitorData: String): String = YouTubeSession.decodeVisitorId(visitorData)
}