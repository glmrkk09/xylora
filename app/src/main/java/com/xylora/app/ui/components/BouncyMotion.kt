package com.xylora.app.ui.components

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.EaseInBack
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin

private const val EXIT_MS = 320

private val SheetExit = CubicBezierEasing(0.36f, 0f, 0.66f, -0.2f)

val ScrimEnter = fadeIn(tween(180))

val ScrimExit = fadeOut(tween(durationMillis = 180, delayMillis = EXIT_MS - 180))

@OptIn(ExperimentalAnimationApi::class)
fun AnimatedVisibilityScope.bouncySheet(): Modifier = Modifier.animateEnterExit(
    enter = slideInVertically(spring(dampingRatio = 0.68f, stiffness = 380f)) { it },
    exit = slideOutVertically(tween(EXIT_MS, easing = SheetExit)) { it },
)

@OptIn(ExperimentalAnimationApi::class)
fun AnimatedVisibilityScope.bouncyMenu(): Modifier = Modifier.animateEnterExit(
    enter = scaleIn(
        spring(dampingRatio = 0.55f, stiffness = 420f),
        initialScale = 0.55f,
        transformOrigin = TransformOrigin(1f, 0f),
    ),
    exit = scaleOut(
        tween(EXIT_MS, easing = EaseInBack),
        targetScale = 0.55f,
        transformOrigin = TransformOrigin(1f, 0f),
    ),
)
