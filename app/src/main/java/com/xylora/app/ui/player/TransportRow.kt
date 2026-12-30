package com.xylora.app.ui.player

import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import com.xylora.app.R
import com.xylora.app.ui.components.Haptic
import com.xylora.app.ui.components.rememberHaptics

@Composable
internal fun rememberIsForeground(): Boolean {
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    return state.isAtLeast(Lifecycle.State.STARTED)
}

/** Previous, play/pause and next with ReChord's conveyor skip and morphing glyph. */
@Composable
internal fun TransportRow(state: NowPlayingState, actions: NowPlayingActions, ink: Color) {
    val resolver = LocalContext.current.contentResolver
    val still = remember { Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
    val haptics = rememberHaptics()
    val back = rememberPlayerSkipMotion(active = true, reduceMotion = still)
    val forward = rememberPlayerSkipMotion(active = true, reduceMotion = still)
    val toggle = rememberPlayerPlayPauseMotion(state.playing, active = true, reduceMotion = still)
    val play = ImageVector.vectorResource(R.drawable.ic_player_play)
    val pause = ImageVector.vectorResource(R.drawable.ic_player_pause)

    Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
        val prevPress = remember { MutableInteractionSource() }
        Box(
            Modifier.size(72.dp)
                .playerSkipPressCircle(back, prevPress, true, ink, 48.dp, 82.dp)
                .clickable(prevPress, null, role = Role.Button) {
                    haptics.play(Haptic.SkipPrevious); back.onTap(); actions.previous()
                },
            contentAlignment = Alignment.Center,
        ) { PlayerSkipGlyph(back, "Previous", ink, Modifier.size(48.dp), previous = true) }

        val playPress = remember { MutableInteractionSource() }
        Box(
            Modifier.size(92.dp)
                .playerPlayPausePressCircle(toggle, playPress, ink, 58.dp, 92.dp)
                .clickable(playPress, null, role = Role.Button) {
                    haptics.play(if (state.playing) Haptic.Pause else Haptic.Resume); toggle.onTap(); actions.playPause()
                },
            contentAlignment = Alignment.Center,
        ) {
            if (state.loading || (state.buffering && !state.playing)) {
                CircularProgressIndicator(color = ink)
            } else {
                PlayerPlayPauseGlyph(
                    toggle, play, pause,
                    painterResource(R.drawable.ic_player_play), painterResource(R.drawable.ic_player_pause),
                    if (state.playing) "Pause" else "Play", ink, Modifier.size(58.dp),
                )
            }
        }

        val nextPress = remember { MutableInteractionSource() }
        Box(
            Modifier.size(72.dp)
                .playerSkipPressCircle(forward, nextPress, true, ink, 48.dp, 82.dp)
                .clickable(nextPress, null, role = Role.Button) {
                    haptics.play(Haptic.SkipNext); forward.onTap(); actions.next()
                },
            contentAlignment = Alignment.Center,
        ) { PlayerSkipGlyph(forward, "Next", ink, Modifier.size(48.dp)) }
    }
}
