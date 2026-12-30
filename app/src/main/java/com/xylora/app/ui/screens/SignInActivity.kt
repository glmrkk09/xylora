package com.xylora.app.ui.screens

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.webkit.CookieManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.key
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xylora.app.data.network.AuthStore
import com.xylora.app.data.network.CapturedSession
import com.xylora.app.data.network.WebSessionMode
import com.xylora.app.data.prefs.AppSettings
import com.xylora.app.di.AppGraph
import com.xylora.app.ui.theme.LocalXyloraAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes
import com.xylora.app.ui.theme.XyloraTheme
import kotlinx.coroutines.launch

/**
 * In-app Google sign-in for YouTube Music. Uses a WebView flow:
 * Google login redirects to music.youtube.com, the live page's `ytcfg` identity
 * is captured only when the listener confirms, and the channel scope / visitor
 * data are installed into the Innertube session. IP rotation is hard-disabled
 * while a Google session is active.
 */
class SignInActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val graph = AppGraph.from(this)
        val mode = when (intent?.getStringExtra(EXTRA_MODE)) {
            WebSessionMode.SWITCH_CHANNEL.name -> WebSessionMode.SWITCH_CHANNEL
            else -> WebSessionMode.SIGN_IN
        }
        val initialCookie = intent?.getStringExtra(EXTRA_COOKIE)
        setContent {
            val settings by graph.prefs.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
            XyloraTheme(settings) {
                SignInScreen(
                    graph = graph,
                    mode = mode,
                    initialCookie = initialCookie,
                    onClose = { finish() },
                    onSaved = {
                        setResult(RESULT_OK)
                        finish()
                    }
                )
            }
        }
    }

    companion object {
        const val EXTRA_MODE = "web_session_mode"
        const val EXTRA_COOKIE = "web_session_cookie"

        fun start(context: Context, mode: WebSessionMode = WebSessionMode.SIGN_IN, cookie: String? = null) {
            val intent = Intent(context, SignInActivity::class.java)
                .putExtra(EXTRA_MODE, mode.name)
            if (!cookie.isNullOrBlank()) intent.putExtra(EXTRA_COOKIE, cookie)
            context.startActivity(intent)
        }

        /** Cookie header currently held by the WebView jar, for diagnostics. */
        fun readWebViewCookies(): String {
            val manager = CookieManager.getInstance()
            val out = LinkedHashMap<String, String>()
            listOf("https://music.youtube.com", "https://www.youtube.com", "https://accounts.google.com")
                .forEach { origin ->
                    runCatching {
                        manager.getCookie(origin)?.split(";")?.forEach { part ->
                            val idx = part.indexOf('=')
                            if (idx > 0) out[part.substring(0, idx).trim()] = part.substring(idx + 1).trim()
                        }
                    }
                }
            return out.entries.joinToString("; ") { "${it.key}=${it.value}" }
        }

        fun hasSession(cookieHeader: String): Boolean = AuthStore.hasApiSid(cookieHeader)

        suspend fun applySession(graph: AppGraph, cookieHeader: String): Boolean =
            graph.applyCapturedSession(
                CapturedSession(
                    cookie = cookieHeader,
                    pageId = null,
                    dataSyncId = null,
                    authUser = null,
                    visitorData = null,
                    clientVersion = null,
                    loggedIn = true,
                )
            )

        suspend fun signOut(graph: AppGraph) = graph.signOutGoogle()
    }
}

@Composable
private fun SignInScreen(
    graph: AppGraph,
    mode: WebSessionMode,
    initialCookie: String?,
    onClose: (() -> Unit)? = null,
    onSaved: () -> Unit
) {
    val accent = LocalXyloraAccent.current
    val scope = rememberCoroutineScope()
    var captureRequest by remember(mode) { mutableIntStateOf(0) }
    var pageReady by remember(mode) { mutableStateOf(false) }
    var confirming by remember(mode) { mutableStateOf(false) }
    var failed by remember(mode) { mutableStateOf(false) }
    var status by remember(mode) { mutableStateOf<String?>(null) }
    var saving by remember(mode) { mutableStateOf(false) }
    var loading by remember(mode) { mutableStateOf(true) }
    var reload by remember(mode) { mutableIntStateOf(0) }
    var pasteDialog by remember { mutableStateOf(false) }
    var pasteInput by remember { mutableStateOf("") }

    val close = onClose ?: { }

    BackHandler { close() }

    fun applyCaptured(captured: CapturedSession) {
        if (saving) return
        saving = true
        failed = false
        status = null
        scope.launch {
            val ok = runCatching { graph.applyCapturedSession(captured) }.getOrDefault(false)
            saving = false
            confirming = false
            if (ok) {
                graph.messages.emit("Signed in to YouTube Music • IP rotation off")
                onSaved()
            } else {
                failed = true
            }
        }
    }

    fun applyPasted(raw: String) {
        if (saving) return
        if (!AuthStore.hasApiSid(raw)) {
            failed = true
            status = "That header has no YouTube API session cookie (SAPISID)."
            return
        }
        applyCaptured(
            CapturedSession(
                cookie = raw,
                pageId = null,
                dataSyncId = null,
                authUser = null,
                visitorData = null,
                clientVersion = null,
                loggedIn = true,
            )
        )
    }

    val caption = when {
        saving -> "Saving your session…"
        status != null -> status.orEmpty()
        failed -> "That profile couldn't be read. Pick another account and try again."
        pageReady -> "Check your profile, then confirm below."
        mode == WebSessionMode.SIGN_IN -> "Use your Google account. You can pick a channel afterwards."
        else -> "Open the avatar menu and switch to the channel you want."
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
                IconButton(onClick = close, modifier = Modifier.clip(CircleShape).background(VPalette.SurfaceHigh)) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = VPalette.TextPrimary)
                }
                Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = {
                        failed = false
                        status = null
                        pageReady = false
                        confirming = false
                        captureRequest = 0
                        reload++
                    },
                    enabled = !saving,
                    modifier = Modifier.clip(CircleShape).background(VPalette.SurfaceHigh),
                ) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Start again", tint = VPalette.TextPrimary)
                }
            }

            Column(Modifier.padding(horizontal = 20.dp)) {
                Text(
                    if (mode == WebSessionMode.SIGN_IN) "Sign in to YouTube Music" else "Choose your profile",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = VPalette.TextPrimary,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    caption,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (failed) VPalette.Warning else VPalette.TextSecondary,
                )
            }

            // A fixed-height slot, so the page doesn't jump when loading ends.
            Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp).height(3.dp)) {
                if (loading || saving) {
                    LinearProgressIndicator(Modifier.fillMaxSize().clip(VShapes.Pill), color = accent.primary)
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp).clip(VShapes.Large)) {
                key(reload) {
                    YtMusicLoginScreen(
                        mode = mode,
                        initialCookie = initialCookie,
                        captureRequest = captureRequest,
                        onPageReady = { ready ->
                            pageReady = ready
                            if (!ready) confirming = false
                        },
                        onCaptureUnavailable = {
                            confirming = false
                            failed = true
                        },
                        onCaptured = { session -> applyCaptured(session) },
                        onLoading = { loading = it },
                    )
                }
            }

            Column(
                Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (pageReady) {
                    Button(
                        onClick = {
                            failed = false
                            confirming = true
                            captureRequest++
                        },
                        enabled = !confirming && !saving,
                        shape = VShapes.Pill,
                        modifier = Modifier.fillMaxWidth().height(52.dp),
                    ) {
                        Text(if (confirming) "Checking…" else "Use this profile", fontWeight = FontWeight.SemiBold)
                    }
                }
                TextButton(onClick = { pasteInput = ""; pasteDialog = true }) {
                    Text("Trouble signing in? Paste a cookie header", color = VPalette.TextSecondary)
                }
            }
        }
    }

    if (pasteDialog) {
        AlertDialog(
            onDismissRequest = { pasteDialog = false },
            containerColor = VPalette.SurfaceElevated,
            title = { Text("Import signed-in cookies", color = VPalette.TextPrimary) },
            text = {
                Column {
                    Text(
                        "Paste a Cookie header from a browser signed in to YouTube Music (needs SAPISID, __Secure-1PAPISID or __Secure-3PAPISID).",
                        style = MaterialTheme.typography.bodySmall,
                        color = VPalette.TextSecondary,
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = pasteInput,
                        onValueChange = { pasteInput = it },
                        modifier = Modifier.fillMaxWidth(),
                        maxLines = 6,
                        label = { Text("name=value; name=value") },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val raw = pasteInput.trim()
                    pasteDialog = false
                    if (raw.isNotBlank()) applyPasted(raw)
                }) { Text("Sign in", color = accent.primary) }
            },
            dismissButton = {
                TextButton(onClick = { pasteDialog = false }) {
                    Text("Cancel", color = VPalette.TextSecondary)
                }
            },
        )
    }
}
