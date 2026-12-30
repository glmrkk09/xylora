package com.xylora.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.xylora.app.di.AppGraph
import com.xylora.app.party.PartyLink
import com.xylora.app.ui.AppRoot
import com.xylora.app.ui.components.CrashCard
import com.xylora.app.ui.theme.XyloraTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

class MainActivity : ComponentActivity() {

    private var pendingVideoId by mutableStateOf<String?>(null)
    var openDownloadsSignal by mutableStateOf(false)
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        volumeControlStream = android.media.AudioManager.STREAM_MUSIC
        enableEdgeToEdge()
        val graph = AppGraph.from(this)
        pendingVideoId = extractVideoId(intent)
        if (savedInstanceState == null) readInvite(intent)
        runCatching {
            if (savedInstanceState == null) {
                runBlocking {
                    val settings = graph.prefs.settings.first()
                    if (settings.profileName.isBlank()) graph.prefs.setProfileName("You")
                }
            }
        }
        requestNotificationPermissionIfNeeded()
        var crash by mutableStateOf(CrashLog.read(this))
        val initialSettings = runBlocking { runCatching { graph.prefs.settings.first() }.getOrNull() } ?: com.xylora.app.data.prefs.AppSettings()
        setContent {
            AppRoot(
                graph = graph,
                initialVideoId = pendingVideoId,
                openDownloadsSignal = openDownloadsSignal,
                initialSettings = initialSettings,
                onVideoConsumed = { pendingVideoId = null },
                onDownloadsOpened = { openDownloadsSignal = false }
            )
            crash?.let { report ->
                XyloraTheme(initialSettings) {
                    CrashCard(report) {
                        CrashLog.clear(this@MainActivity)
                        crash = null
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        readInvite(intent)
        extractVideoId(intent)?.let { pendingVideoId = it }
        if (intent.getBooleanExtra(EXTRA_OPEN_DOWNLOADS, false)) openDownloadsSignal = true
    }

    private fun readInvite(intent: Intent?) {
        val data = intent?.data ?: return
        val invite = when {
            data.scheme == "xylora" && data.host == "party" ->
                PartyLink.invite(data.getQueryParameter("server"), data.getQueryParameter("code"), data.getQueryParameter("by"))
            data.scheme == "https" && data.pathSegments.size == 2 && data.pathSegments[0] == "j" ->
                PartyLink.invite("https://${data.host}", data.pathSegments[1])
            else -> null
        }
        invite?.let { PartyLink.pending.value = it }
    }

    private fun extractVideoId(intent: Intent?): String? {
        val data: Uri = intent?.data ?: return null
        return extractFromUri(data)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                runCatching { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4102) }
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_DOWNLOADS = "open_downloads"

        fun extractFromUri(uri: Uri): String? {
            val host = uri.host?.lowercase() ?: return null
            return when {
                host.endsWith("youtu.be") -> uri.lastPathSegment?.takeIf { it.length in 6..20 }
                host.endsWith("youtube.com") -> {
                    val v = uri.getQueryParameter("v")
                    if (!v.isNullOrBlank()) v
                    else {
                        val segments = uri.pathSegments
                        val idx = segments.indexOfFirst { it == "shorts" || it == "embed" || it == "live" || it == "v" }
                        if (idx >= 0) segments.getOrNull(idx + 1) else null
                    }
                }
                else -> null
            }
        }
    }
}
