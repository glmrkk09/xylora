package com.xylora.app.ui.components

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

enum class Haptic { Tick, Tap, Select, ToggleOn, ToggleOff, SkipNext, SkipPrevious, Resume, Pause, Expand, Slam }

/** Compact device haptics, respecting the system touch-feedback switch. */
class Haptics(private val context: Context) {
    private val vibrator: Vibrator? = runCatching {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            app.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            app.getSystemService(Vibrator::class.java)
        }
    }.getOrNull()

    fun play(haptic: Haptic) {
        val v = vibrator ?: return
        if (!runCatching { v.hasVibrator() }.getOrDefault(false)) return
        val enabled = runCatching {
            android.provider.Settings.System.getInt(
                context.contentResolver,
                android.provider.Settings.System.HAPTIC_FEEDBACK_ENABLED,
                1,
            ) != 0
        }.getOrDefault(true)
        if (!enabled) return
        val ms = when (haptic) {
            Haptic.Tick -> 6L
            Haptic.Tap -> 10L
            Haptic.Select -> 14L
            Haptic.ToggleOn, Haptic.ToggleOff -> 16L
            Haptic.SkipNext, Haptic.SkipPrevious -> 22L
            Haptic.Resume, Haptic.Pause -> 18L
            Haptic.Expand -> 12L
            Haptic.Slam -> 28L
        }
        val amp = when (haptic) {
            Haptic.Tick -> 70
            Haptic.Tap, Haptic.Select -> 110
            Haptic.ToggleOn -> 150
            Haptic.ToggleOff -> 120
            Haptic.SkipNext, Haptic.SkipPrevious -> 130
            Haptic.Resume, Haptic.Pause -> 140
            Haptic.Expand -> 100
            Haptic.Slam -> 190
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                v.vibrate(VibrationEffect.createOneShot(ms, amp))
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(ms)
            }
        }
    }
}

@Composable
fun rememberHaptics(): Haptics {
    val context = LocalContext.current
    return remember(context) { Haptics(context) }
}
