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
import androidx.compose.material3.CircularProgressIndicator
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
import com.xylora.app.ui.theme.LocalVitreoAccent
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VitreoTheme
import kotlinx.coroutines.launch

/**
 * In-app Google sign-in for YouTube Music. Uses the same WebView flow as ReChord:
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
            VitreoTheme(settings) {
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
    val accent = LocalVitreoAccent.current
    val scope = rememberCoroutineScope()
    var captureRequest by remember(mode) { mutableIntStateOf(0) }
    var pageReady by remember(mode) { mutableStateOf(false) }
    var confirming by remember(mode) { mutableStateOf(false) }
    var failed by remember(mode) { mutableStateOf(false) }
    var status by remember(mode) { mutableStateOf<String?>(null) }
    var saving by remember(mode) { mutableStateOf(false) }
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

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = close) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = "Close",
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (mode == WebSessionMode.SIGN_IN) "Sign in to YouTube Music" else "Choose profile",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onBackground,
                    )
                    val caption = when {
                        saving -> "Saving session…"
                        status != null -> status
                        pageReady && failed -> "That profile could not be read. Pick another account in the page."
                        pageReady -> "Pick your profile on the page, then confirm. IP rotation stays off."
                        mode == WebSessionMode.SIGN_IN -> "Sign in with Google. Multi-channel accounts can choose a channel first."
                        else -> "Open the avatar menu on the page and switch to the channel you want."
                    }
                    if (caption != null) {
                        Text(
                            text = caption,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (failed) VPalette.Warning else MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                        )
                    }
                }
                if (saving) {
                    CircularProgressIndicator(
                        modifier = Modifier.padding(end = 12.dp).size(20.dp),
                        strokeWidth = 2.dp,
                        color = accent.primary,
                    )
                }
            }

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
                modifier = Modifier.weight(1f),
            )

            Row(
                Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                TextButton(
                    onClick = {
                        pasteInput = ""
                        pasteDialog = true
                    }
                ) {
                    Text("Paste a cookie header", color = accent.primary)
                }
                Spacer(Modifier.weight(1f))
                if (pageReady) {
                    TextButton(
                        onClick = {
                            failed = false
                            confirming = true
                            captureRequest++
                        },
                        enabled = !confirming && !saving,
                    ) {
                        Text(
                            if (confirming) "Checking…" else if (mode == WebSessionMode.SWITCH_CHANNEL) "Use this profile" else "Use this profile",
                            color = accent.primary,
                        )
                    }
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
