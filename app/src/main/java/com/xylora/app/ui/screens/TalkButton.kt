package com.xylora.app.ui.screens

import android.Manifest
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.xylora.app.party.PartyVoice
import com.xylora.app.ui.theme.VPalette
import com.xylora.app.ui.theme.VShapes

/** Press and hold to speak to the party; release to stop. */
@Composable
fun TalkButton(enabled: Boolean) {
    val context = LocalContext.current
    var held by remember { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val message = if (granted) "Now hold the button to talk" else "Allow the microphone in app settings to talk"
        Toast.makeText(context, message, Toast.LENGTH_LONG).show()
    }
    DisposableEffect(Unit) { onDispose { PartyVoice.stopTalking() } }

    Box(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .height(64.dp)
            .clip(VShapes.Pill)
            .background(if (held) VPalette.Success else VPalette.SurfaceHigh)
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(onPress = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                        ask.launch(Manifest.permission.RECORD_AUDIO)
                        return@detectTapGestures
                    }
                    held = true
                    PartyVoice.startTalking()
                    try {
                        tryAwaitRelease()
                    } finally {
                        held = false
                        PartyVoice.stopTalking()
                    }
                })
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            when {
                !enabled -> "Reconnecting…"
                held -> "🎙️ Talking… release to stop"
                else -> "🎙️ Hold to talk"
            },
            style = MaterialTheme.typography.titleMedium,
            color = if (held) VPalette.OnAccent else VPalette.TextPrimary,
        )
    }
}
