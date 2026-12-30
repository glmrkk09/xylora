package com.xylora.app.ui

import android.media.AudioManager
import android.media.ToneGenerator
import android.os.VibrationEffect
import android.os.Vibrator
import android.widget.Toast
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import com.xylora.app.party.PartyClient
import kotlinx.coroutines.delay

object PartyPranks {
    /** The "Let others prank me" switch in the room. */
    var allowed by mutableStateOf(true)
}

/** Plays pranks aimed at you on the whole app, whichever screen you are on. */
@Composable
fun rememberPrankModifier(): Modifier {
    val context = LocalContext.current
    val shake = remember { Animatable(0f) }
    val turn = remember { Animatable(0f) }

    LaunchedEffect(Unit) {
        // One at a time: anything sent while a prank is running is dropped, so it can't be stacked.
        PartyClient.effects.collect { fx ->
            val party = PartyClient.state.value
            if (!PartyPranks.allowed || fx.to.isEmpty() || fx.to != party.you?.memberId) return@collect
            val who = party.members.firstOrNull { it.memberId == fx.from }?.displayName ?: "Someone"
            val vibrator = context.getSystemService(Vibrator::class.java)
            fun buzz(vararg timings: Long) {
                runCatching { vibrator?.vibrate(VibrationEffect.createWaveform(timings, -1)) }
            }
            fun announce(what: String) = Toast.makeText(context, "$who $what", Toast.LENGTH_SHORT).show()

            when (fx.kind) {
                "shake" -> {
                    announce("is shaking your screen")
                    buzz(0, 2500)
                    repeat(50) { shake.animateTo(if (it % 2 == 0) 60f else -60f, tween(45)) }
                    shake.animateTo(0f, tween(80))
                }
                "buzz" -> {
                    announce("buzzed you")
                    buzz(0, 600, 120, 600, 120, 150, 80, 150, 80, 1200)
                    delay(3100)
                }
                "horn" -> {
                    announce("honked at you")
                    // Full tone level, still limited by your own media volume.
                    runCatching {
                        val tone = ToneGenerator(AudioManager.STREAM_MUSIC, ToneGenerator.MAX_VOLUME)
                        try {
                            repeat(3) {
                                tone.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 600)
                                delay(750)
                            }
                        } finally {
                            tone.release()
                        }
                    }
                }
                "flip" -> {
                    announce("flipped your screen")
                    turn.animateTo(180f, tween(350))
                    delay(6000)
                    turn.animateTo(360f, tween(350))
                    turn.snapTo(0f)
                }
            }
        }
    }

    return Modifier.graphicsLayer {
        translationX = shake.value
        rotationZ = turn.value + shake.value / 25f
    }
}
