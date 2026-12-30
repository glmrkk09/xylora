package com.xylora.app.ui.screens

import android.content.Context
import android.content.Intent
import android.media.audiofx.Virtualizer
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.NightsStay
import androidx.compose.material.icons.rounded.Voicemail
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Speaker
import androidx.compose.material.icons.rounded.SurroundSound
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.xylora.app.playback.EightDAudio
import com.xylora.app.playback.EightDMode
import com.xylora.app.ui.components.isGlassSupported
import com.xylora.app.ui.components.liquidGlass
import com.xylora.app.ui.player.VolumeRow
import com.xylora.app.ui.player.rememberArtworkLook
import com.xylora.app.ui.theme.VPalette

/** Held outside the screen so the effect stays on after the player is closed. */
private object SpatialAudio {
    var on by mutableStateOf(false)
        private set
    private var effect: Virtualizer? = null

    /** False when this phone can't apply the effect. */
    fun set(enable: Boolean, session: Int): Boolean = runCatching {
        effect?.release()
        effect = null
        if (enable) {
            effect = Virtualizer(0, session).apply {
                setStrength(1000.toShort())
                enabled = true
            }
        }
        on = enable
    }.onFailure { on = false }.isSuccess
}

@androidx.annotation.OptIn(UnstableApi::class)
@Composable
internal fun OutputSheet(
    player: ExoPlayer,
    artwork: String,
    onDismiss: () -> Unit,
    onListenTogether: () -> Unit,
    onMessage: (String) -> Unit,
    panelModifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val ink = rememberArtworkLook(artwork).ink
    val shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp)
    BackHandler(onBack = onDismiss)
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.4f))
            .pointerInput(Unit) { detectTapGestures { onDismiss() } }
            .statusBarsPadding(),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            panelModifier
                .fillMaxWidth()
                // Devices without glass support need a solid panel.
                .then(if (isGlassSupported()) Modifier else Modifier.background(VPalette.SurfaceElevated, shape))
                .liquidGlass(shape, surfaceTint = Color(0xFF121212).copy(alpha = 0.65f))
                .pointerInput(Unit) { detectTapGestures { } }
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Swipe the handle down to close.
            Box(
                Modifier.fillMaxWidth().height(28.dp).pointerInput(Unit) {
                    var total = 0f
                    detectVerticalDragGestures(
                        onDragStart = { total = 0f },
                        onDragEnd = { if (total > 40f) onDismiss() },
                    ) { _, delta -> total += delta }
                },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(36.dp, 4.dp).background(Color.White.copy(alpha = 0.3f), CircleShape))
            }
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Audio output", color = VPalette.TextPrimary, style = MaterialTheme.typography.titleLarge)
                OutputRow(Icons.Rounded.PhoneAndroid, "This phone", "Playing here", Icons.Rounded.Check, onDismiss)
                OutputRow(Icons.Rounded.Cast, "Cast", "Choose a speaker or screen", Icons.Rounded.ChevronRight) {
                    if (!openCast(context)) onMessage("This phone has no cast settings")
                    onDismiss()
                }
                OutputRow(Icons.Rounded.Groups, "Listen together", "Share a code and play the same music, in time", Icons.Rounded.ChevronRight, onListenTogether)
                OutputRow(
                    Icons.Rounded.Speaker,
                    "Spatial audio",
                    if (SpatialAudio.on) "Spatial audio is on" else "Wider sound on headphones",
                    Icons.Rounded.Check.takeIf { SpatialAudio.on },
                ) {
                    if (!SpatialAudio.set(!SpatialAudio.on, player.audioSessionId)) onMessage("Spatial audio isn't supported on this phone")
                }
                OutputRow(
                    Icons.Rounded.SurroundSound,
                    "8D audio",
                    if (EightDAudio.on) "${EightDAudio.mode.label} mode is on" else "Surround effects, use headphones",
                    Icons.Rounded.Check.takeIf { EightDAudio.on },
                ) {
                    EightDAudio.toggle()
                    SlowedPlayback.sync(player)
                }
                if (EightDAudio.on) {
                    EightDModes { mode ->
                        EightDAudio.select(mode)
                        SlowedPlayback.sync(player)
                    }
                }
                Box(Modifier.fillMaxWidth().background(Color.White.copy(alpha = 0.08f), RoundedCornerShape(18.dp)).padding(vertical = 8.dp)) {
                    VolumeRow(ink)
                }
            }
        }
    }
}

private object SlowedPlayback {
    private var previous: PlaybackParameters? = null

    fun sync(player: ExoPlayer) {
        val speed = if (EightDAudio.on) EightDAudio.mode.speed else 1f
        if (speed != 1f) {
            if (previous == null) previous = player.playbackParameters
            player.playbackParameters = PlaybackParameters(speed, speed)
        } else {
            previous?.let { player.playbackParameters = it }
            previous = null
        }
    }
}

@Composable
private fun EightDModes(onSelect: (EightDMode) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        EightDMode.entries.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Max), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { mode ->
                    EightDModeCard(mode, EightDAudio.mode == mode, Modifier.weight(1f).fillMaxHeight()) { onSelect(mode) }
                }
            }
        }
    }
}

@Composable
private fun EightDModeCard(mode: EightDMode, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    val ink = if (selected) Color.Black else VPalette.TextPrimary
    val icon = when (mode) {
        EightDMode.CLASSIC -> Icons.Rounded.Autorenew
        EightDMode.BASS_LOCK -> Icons.Rounded.GraphicEq
        EightDMode.SLOWED -> Icons.Rounded.Bedtime
        EightDMode.ELEVATION -> Icons.Rounded.SwapVert
        EightDMode.SIXTEEN -> Icons.Rounded.Bolt
        EightDMode.CASSETTE -> Icons.Rounded.Voicemail
        EightDMode.VINYL -> Icons.Rounded.Album
        EightDMode.MIDNIGHT -> Icons.Rounded.NightsStay
    }
    Column(
        modifier
            .clip(shape)
            .background(if (selected) Color.White else Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = if (selected) 1f else 0.12f), shape)
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(26.dp))
        Text(mode.label, color = ink, style = MaterialTheme.typography.titleSmall)
        Text(mode.summary, color = ink.copy(alpha = 0.65f), style = MaterialTheme.typography.bodySmall)
    }
}

/** The system's output switcher where there is one, otherwise the cast settings page. */
private fun openCast(context: Context): Boolean =
    listOf("com.android.settings.panel.action.MEDIA_OUTPUT", Settings.ACTION_CAST_SETTINGS).any { action ->
        runCatching {
            context.startActivity(Intent(action).putExtra("com.android.settings.panel.extra.PACKAGE_NAME", context.packageName))
        }.isSuccess
    }

@Composable
private fun OutputRow(icon: ImageVector, title: String, subtitle: String, trailing: ImageVector?, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).background(Color.White.copy(alpha = 0.12f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = VPalette.TextPrimary, modifier = Modifier.size(22.dp))
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = VPalette.TextPrimary, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, color = VPalette.TextSecondary, style = MaterialTheme.typography.bodySmall)
        }
        if (trailing != null) Icon(trailing, contentDescription = null, tint = VPalette.TextPrimary)
    }
}
