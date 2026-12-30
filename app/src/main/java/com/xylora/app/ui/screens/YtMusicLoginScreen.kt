package com.xylora.app.ui.screens

import android.annotation.SuppressLint
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.xylora.app.AppLog
import com.xylora.app.data.network.AuthStore
import com.xylora.app.data.network.BrowserSession
import com.xylora.app.data.network.CapturedSession
import com.xylora.app.data.network.WebSessionMode
import com.xylora.app.data.network.YouTubeSession
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

private const val MUSIC_ORIGIN = "https://music.youtube.com"

const val GOOGLE_MUSIC_LOGIN_URL =
    "https://accounts.google.com/ServiceLogin" +
        "?ltmpl=music&service=youtube&prompt=select_account" +
        "&continue=https%3A%2F%2Fmusic.youtube.com%2F"

/** Keeps page console output out of logcat. */
internal open class QuietWebChromeClient : WebChromeClient() {
    override fun onConsoleMessage(consoleMessage: ConsoleMessage): Boolean = true
}

/**
 * In-app Google sign-in for YouTube Music and the channel switcher.
 *
 * [WebSessionMode.SIGN_IN] loads the standard Google login with
 * `continue=music.youtube.com`. When Google redirects back to music.youtube.com
 * the listener confirms the profile shown by the live page, leaving a multi-channel
 * account room to pick its channel first. Browser Google cookies are cleared on the
 * way in without visiting Google's logout endpoint, so adding an account cannot
 * invalidate a saved session.
 *
 * [WebSessionMode.SWITCH_CHANNEL] keeps those cookies and opens YouTube Music
 * itself so the avatar menu's own Accounts list can be used. Nothing is captured
 * automatically; it is read when the host raises [captureRequest].
 *
 * Either way the identity is read from the live page's `ytcfg`, never guessed later.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YtMusicLoginScreen(
    mode: WebSessionMode,
    initialCookie: String? = null,
    onCaptured: (CapturedSession) -> Unit,
    modifier: Modifier = Modifier,
    captureRequest: Int = 0,
    onCaptureUnavailable: () -> Unit = {},
    onPageReady: (Boolean) -> Unit = {},
    onLoading: (Boolean) -> Unit = {},
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    val currentOnCaptured by rememberUpdatedState(onCaptured)
    val currentOnUnavailable by rememberUpdatedState(onCaptureUnavailable)
    val currentOnPageReady by rememberUpdatedState(onPageReady)
    val currentOnLoading by rememberUpdatedState(onLoading)

    LaunchedEffect(captureRequest) {
        if (captureRequest == 0) return@LaunchedEffect
        val view = webView
        if (view == null) currentOnUnavailable()
        else captureFrom(view, currentOnCaptured, currentOnUnavailable)
    }

    AndroidView(
        modifier = modifier.fillMaxSize(),
        factory = { context ->
            if (mode != WebSessionMode.SIGN_IN) {
                initialCookie?.takeIf { it.isNotBlank() }?.let(BrowserSession::installGoogleCookies)
            }
            WebView(context).apply {
                if (mode == WebSessionMode.SIGN_IN) {
                    runCatching {
                        clearCache(true)
                        clearHistory()
                        clearFormData()
                    }
                }
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.databaseEnabled = true
                settings.javaScriptCanOpenWindowsAutomatically = true
                runCatching {
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                }
                webChromeClient = QuietWebChromeClient()
                webViewClient = object : WebViewClient() {
                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        currentOnLoading(true)
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        currentOnLoading(false)
                        // Reaching the Music origin only enables confirmation.
                        // A multi-channel login can still be waiting for the
                        // listener to choose an identity on this page.
                        currentOnPageReady(url?.startsWith(MUSIC_ORIGIN) == true)
                        // First sign-in finishes by itself once the page reports an account.
                        if (mode == WebSessionMode.SIGN_IN && view != null && url?.startsWith(MUSIC_ORIGIN) == true) {
                            captureFrom(view, currentOnCaptured) {}
                        }
                    }
                }
                webView = this
                if (mode == WebSessionMode.SIGN_IN) {
                    // Load only once the old cookies are really gone.
                    BrowserSession.resetForSignIn { loadUrl(GOOGLE_MUSIC_LOGIN_URL) }
                } else {
                    loadUrl("$MUSIC_ORIGIN/")
                }
            }
        },
    )
}

private fun captureFrom(
    view: WebView,
    onCaptured: (CapturedSession) -> Unit,
    onUnavailable: () -> Unit,
) {
    val cookies = CookieManager.getInstance().getCookie(MUSIC_ORIGIN)
    if (cookies == null || !AuthStore.hasApiSid(cookies)) {
        onUnavailable()
        return
    }
    // Flush before the screen closes; a late jar write is read by the next sign-in instead.
    runCatching { CookieManager.getInstance().flush() }

    view.evaluateJavascript(YTCFG_PROBE) { raw ->
        val config = raw.parseConfig()
        val loggedIn = config?.get("loggedIn").let {
            it is JsonPrimitive && it.content == "true"
        }
        if (config == null || !loggedIn) {
            AppLog.error("SignIn", "confirmation requested before the page exposed a signed-in identity")
            onUnavailable()
            return@evaluateJavascript
        }
        val pageId = config.string("pageId")
        onCaptured(
            CapturedSession(
                cookie = cookies,
                dataSyncId = pageId ?: YouTubeSession.normalizeDataSyncId(config.string("dataSyncId")),
                pageId = pageId,
                authUser = config.string("authUser"),
                visitorData = config.string("visitorData"),
                clientVersion = config.string("clientVersion"),
                loggedIn = true,
            ),
        )
    }
}

/**
 * The identity of the page as the page itself has it. Returns an object rather than
 * a string so the WebView serialises it; a page without `ytcfg` returns null.
 */
private const val YTCFG_PROBE = """
(function () {
  try {
    if (!window.ytcfg || !window.ytcfg.get) return null;
    var get = function (key) {
      var value = window.ytcfg.get(key);
      return (value === undefined || value === null || value === '') ? null : String(value);
    };
    return {
      loggedIn: String(!!window.ytcfg.get('LOGGED_IN')),
      pageId: get('DELEGATED_SESSION_ID'),
      dataSyncId: get('DATASYNC_ID'),
      authUser: get('SESSION_INDEX'),
      visitorData: get('VISITOR_DATA'),
      clientVersion: get('INNERTUBE_CLIENT_VERSION')
    };
  } catch (e) {
    return null;
  }
})()
"""

private val json = Json { ignoreUnknownKeys = true }

private fun String?.parseConfig(): JsonObject? =
    this?.let { runCatching { json.parseToJsonElement(it).jsonObject }.getOrNull() }

private fun JsonObject.string(key: String): String? =
    (this[key] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
