package com.xylora.app.ui.components

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedScope = compositionLocalOf<SharedTransitionScope?> { null }
val LocalScreenScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/** Marks a search box, so it glides from its place on one screen to its place on the next. */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedSearchBar(): Modifier {
    val shared = LocalSharedScope.current ?: return this
    val screen = LocalScreenScope.current ?: return this
    return with(shared) {
        this@sharedSearchBar.sharedBounds(
            rememberSharedContentState("search-bar"),
            screen,
            boundsTransform = { _, _ -> spring(dampingRatio = 0.85f, stiffness = 320f) },
        )
    }
}
