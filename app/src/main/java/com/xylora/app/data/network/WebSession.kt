package com.xylora.app.data.network

import android.webkit.CookieManager
import android.webkit.WebStorage
import com.xylora.app.AppLog

/** What the in-app browser is being opened for. */
enum class WebSessionMode {
    /** No usable session yet: sign in to Google. */
    SIGN_IN,

    /**
     * Already signed in, but on the wrong channel. Opens YouTube Music itself
     * so its own Accounts switcher can be used, and takes the session from
     * whatever page the listener ends up on.
     */
    SWITCH_CHANNEL,
}

/**
 * A session lifted out of the in-app browser: the cookie, plus who the page
 * being looked at says it is. Identity fields come from the live page's
 * `ytcfg`.
 */
data class CapturedSession(
    val cookie: String,
    /** `DELEGATED_SESSION_ID` — set only while a brand channel is selected. */
    val pageId: String?,
    /** Active identity used as `context.user.onBehalfOfUser`. */
    val dataSyncId: String?,
    /** `SESSION_INDEX` — which Google account in the cookie jar. */
    val authUser: String?,
    val visitorData: String?,
    val clientVersion: String?,
    /** Whether the page reported itself signed in at all. */
    val loggedIn: Boolean,
)

/** A cookie can sign Innertube requests only when it carries an API SID. */
object AuthStore {
    fun hasApiSid(cookieHeader: String): Boolean {
        val names = cookieHeader.split(';')
            .map { it.substringBefore('=').trim() }
            .filter { it.isNotEmpty() }
            .toSet()
        return names.any { it in setOf("SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID") }
    }
}

/**
 * The WebView's own cookie jar, which is not the app's. The two stores are separate, so signing out must clear the browser's Google cookies
 * by name without wiping unrelated in-app browser logins.
 */
object BrowserSession {

    /**
     * Empties the in-app browser's jar before a fresh sign-in. Expiring cookies one
     * by one can leave some behind, and Google then reports a cookie problem. The
     * app's saved session lives in a separate store and is not touched.
     */
    fun resetForSignIn(onDone: () -> Unit) {
        val manager = runCatching { CookieManager.getInstance() }.getOrElse {
            AppLog.error("SignIn", "no cookie manager to reset: ${it.message}")
            onDone()
            return
        }
        manager.removeAllCookies {
            runCatching {
                WebStorage.getInstance().deleteAllData()
                manager.flush()
            }
            onDone()
        }
    }

    fun installGoogleCookies(cookieHeader: String) {
        clearGoogleCookies()
        val manager = runCatching { CookieManager.getInstance() }.getOrElse {
            AppLog.error("SignIn", "no cookie manager to restore: ${it.message}")
            return
        }
        val entries = cookieHeader.split(';').mapNotNull { entry ->
            val name = entry.substringBefore('=').trim()
            val value = entry.substringAfter('=', "").trim()
            if (name.isEmpty() || value.isEmpty()) null else "$name=$value; Path=/; Secure"
        }
        YOUTUBE_ORIGINS.forEach { origin ->
            entries.forEach { cookie -> runCatching { manager.setCookie(origin, cookie) } }
        }
        runCatching { manager.flush() }
        AppLog.log("SignIn", "restored ${entries.size} browser cookies for the selected account")
    }

    /**
     * Forgets only the Google login held by the in-app browser: Google origins,
     * cookies expired by name, and WebStorage for those origins. Never touches
     * non-Google origins and never visits Google's logout endpoint.
     */
    fun clearGoogleCookies() {
        val manager = runCatching { CookieManager.getInstance() }.getOrElse {
            AppLog.error("SignIn", "no cookie manager to clear: ${it.message}")
            return
        }
        var cleared = 0
        GOOGLE_ORIGINS.forEach { origin ->
            val jar = runCatching { manager.getCookie(origin) }.getOrNull() ?: return@forEach
            val host = origin.substringAfter("://")
            jar.split(';').forEach entryLoop@{ entry ->
                val name = entry.substringBefore('=').trim()
                if (name.isEmpty()) return@entryLoop
                val expired = "$name=; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Max-Age=0; Secure"
                runCatching {
                    manager.setCookie(origin, "$expired; Path=/")
                    manager.setCookie(origin, "$expired; Path=/; Domain=$host")
                    manager.setCookie(origin, "$expired; Path=/; Domain=.$host")
                    manager.setCookie(origin, "$expired; Path=/accounts")
                    manager.setCookie(origin, "$expired; Path=/ServiceLogin")
                }
                cleared++
            }
        }
        runCatching {
            val storage = WebStorage.getInstance()
            GOOGLE_ORIGINS.forEach { origin -> runCatching { storage.deleteOrigin(origin) } }
            manager.flush()
        }
        AppLog.log("SignIn", "cleared $cleared browser cookies for Google")
    }

    private val GOOGLE_ORIGINS = listOf(
        "https://music.youtube.com",
        "https://www.youtube.com",
        "https://youtube.com",
        "https://accounts.google.com",
        "https://www.google.com",
        "https://google.com",
        "https://www.google.com.ph",
        "https://accounts.google.com.ph",
    )

    private val YOUTUBE_ORIGINS = listOf(
        "https://music.youtube.com",
        "https://www.youtube.com",
        "https://youtube.com",
    )
}
