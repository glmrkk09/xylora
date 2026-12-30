package com.xylora.app.ui.player

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xylora.app.ui.components.Haptic
import com.xylora.app.ui.components.rememberHaptics
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** A frosted pane: a soft top-lit fill inside a bright rim. */
internal fun Modifier.glass(shape: Shape, alpha: Float = 0.10f): Modifier = clip(shape)
    .background(Brush.verticalGradient(listOf(Color.White.copy(alpha = alpha + 0.10f), Color.White.copy(alpha = alpha))))
    .border(
        0.8.dp,
        Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.45f), Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.20f))),
        shape,
    )

/**
 * A round glass button that sinks under the finger and springs back. Its icon
 * morphs when it changes, and [nudge] flicks it sideways (-1 back, 1 forward).
 */
@Composable
internal fun GlassButton(
    icon: ImageVector,
    label: String,
    ink: Color,
    onClick: () -> Unit,
    size: Dp = 44.dp,
    iconSize: Dp = 22.dp,
    active: Boolean = false,
    glassAlpha: Float = 0.08f,
    nudge: Float = 0f,
    haptic: Haptic = Haptic.Tap,
) {
    val interaction = remember { MutableInteractionSource() }
    val scale = remember { Animatable(1f) }
    val shift = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()

    LaunchedEffect(interaction) {
        interaction.interactions.collectLatest {
            if (it is PressInteraction.Press) {
                scale.animateTo(0.84f, tween(90))
            } else if (it is PressInteraction.Release || it is PressInteraction.Cancel) {
                // A quick tap still gets a visible dip.
                if (scale.value > 0.9f) scale.animateTo(0.86f, tween(60))
                scale.animateTo(1f, spring(dampingRatio = 0.42f, stiffness = 450f))
            }
        }
    }

    val fill by animateColorAsState(if (active) ink else Color.Transparent, tween(220), label = "fill")
    val tint by animateColorAsState(if (active) Color.Black.copy(alpha = 0.75f) else ink, tween(220), label = "tint")

    Box(
        Modifier
            .size(size)
            .graphicsLayer {
                scaleX = scale.value
                scaleY = scale.value
            }
            // Brightens while pressed.
            .glass(CircleShape, glassAlpha)
            .background(fill)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button) {
                haptics.play(haptic)
                if (nudge != 0f) {
                    scope.launch {
                        shift.animateTo(nudge, tween(90))
                        shift.animateTo(0f, spring(dampingRatio = 0.35f, stiffness = 500f))
                    }
                }
                onClick()
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(size).graphicsLayer { alpha = ((1f - scale.value) * 2f).coerceIn(0f, 1f) }.background(Color.White.copy(alpha = 0.22f)))
        AnimatedContent(
            targetState = icon,
            transitionSpec = {
                (scaleIn(spring(dampingRatio = 0.55f, stiffness = 500f), initialScale = 0.4f) + fadeIn()) togetherWith
                    (scaleOut(targetScale = 0.4f) + fadeOut(tween(90)))
            },
            label = "icon",
        ) { shown ->
            Icon(
                shown,
                contentDescription = label,
                tint = tint,
                modifier = Modifier.size(iconSize).graphicsLayer { translationX = shift.value * 7.dp.toPx() },
            )
        }
    }
}
