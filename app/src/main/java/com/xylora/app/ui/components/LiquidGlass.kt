/*
 * Glass rendering is Kyant0/backdrop (Apache-2.0), vendored at
 * [com.xylora.app.ui.components.backdrop]. This file is integration glue
 * adapted from ReChord, itself adapted from EchoMusicApp/Echo-Music.
 */
package com.xylora.app.ui.components

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.xylora.app.ui.components.backdrop.Backdrop
import com.xylora.app.ui.components.backdrop.BackdropEffectScope
import com.xylora.app.ui.components.backdrop.backdrops.LayerBackdrop
import com.xylora.app.ui.components.backdrop.drawBackdrop
import com.xylora.app.ui.components.backdrop.effects.blur
import com.xylora.app.ui.components.backdrop.effects.colorControls
import com.xylora.app.ui.components.backdrop.effects.lens
import com.xylora.app.ui.components.backdrop.highlight.Highlight
import com.xylora.app.ui.components.backdrop.highlight.HighlightElement
import com.xylora.app.ui.components.backdrop.internal.ShapeProvider
import com.xylora.app.ui.components.backdrop.shadow.Shadow
import com.xylora.app.ui.theme.LocalXyloraGlass

/** Whether the liquid glass nav bar is turned on. */
val LocalLiquidGlassEnabled = staticCompositionLocalOf { true }

/** The backdrop content (app UI) that a liquid glass surface samples from. */
val LocalAppBackdrop = staticCompositionLocalOf<Backdrop> { error("No AppBackdrop provided") }

internal val LocalGlassExport = compositionLocalOf<LayerBackdrop?> { null }

/** Backdrop RenderEffect needs API 31+. */
fun isGlassSupported(sdkInt: Int = Build.VERSION.SDK_INT): Boolean = sdkInt >= Build.VERSION_CODES.S

private const val VIBRANCY = 1f
private const val BLUR_RADIUS_DP = 8f
private const val LENS_HEIGHT = 0.5f
private const val LENS_AMOUNT = 0.5f
private const val LENS_MAX_DP = 48f
private const val SURFACE_OPACITY = 0.4f
private const val GLASS_RESOLUTION_SCALE = 0.33f
private const val FROST_BLUR_RADIUS_DP = 16f
private const val FROST_RESOLUTION_SCALE = 0.25f

internal val GLASS_EDGE_WIDTH = 0.5.dp
internal val GLASS_EDGE_COLOR = Color.White.copy(alpha = 0.10f)

@Composable
fun glassContentColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) Color.Black else Color.White

@Composable
fun glassIndicatorColor(): Color =
    if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) {
        Color.White.copy(alpha = 0.5f)
    } else {
        Color.White.copy(alpha = DARK_INDICATOR_OPACITY)
    }

private const val DARK_INDICATOR_OPACITY = 0.14f

/** Lightweight glass: tint, directional highlight and hairline, no backdrop capture. */
@Composable
fun Modifier.lightweightLiquidGlass(
    shape: CornerBasedShape,
    fallbackColor: Color,
): Modifier {
    val useGlass = LocalLiquidGlassEnabled.current && isGlassSupported()
    val shapeProvider = remember(shape) { ShapeProvider { shape } }
    return clip(shape)
        .background(
            color = if (useGlass) Color(0xFF121212).copy(alpha = SURFACE_OPACITY) else fallbackColor,
            shape = shape,
        )
        .then(
            if (useGlass) {
                HighlightElement(shapeProvider = shapeProvider, highlight = { Highlight.Default })
            } else Modifier
        )
        .border(GLASS_EDGE_WIDTH, GLASS_EDGE_COLOR, shape)
}

/** Just the rim of liquid glass for controls that keep their own fill. */
@Composable
fun Modifier.liquidGlassRim(shape: CornerBasedShape): Modifier {
    if (!LocalLiquidGlassEnabled.current || !isGlassSupported()) return this
    val shapeProvider = remember(shape) { ShapeProvider { shape } }
    return then(HighlightElement(shapeProvider = shapeProvider, highlight = { Highlight.Default }))
}

/**
 * Liquid glass surface sampling [LocalAppBackdrop]: vibrancy, blur, lens refraction
 * and theme-adaptive tint. Falls back to a solid surface when the user asks for
 * reduced dynamic blur or the device is below API 31.
 */
@Composable
fun Modifier.liquidGlass(
    shape: CornerBasedShape,
    surfaceTint: Color? = null,
): Modifier {
    if (!isGlassSupported()) return this
    val glassSettings = LocalXyloraGlass.current
    if (!glassSettings.liquidGlass) {
        return background(MaterialTheme.colorScheme.surface, shape)
            .border(GLASS_EDGE_WIDTH, GLASS_EDGE_COLOR, shape)
    }
    if (glassSettings.reduceDynamicBlur) {
        return background(MaterialTheme.colorScheme.surface, shape)
            .border(GLASS_EDGE_WIDTH, GLASS_EDGE_COLOR, shape)
    }
    val glassPerformance = glassSettings.glassPerformance
    val backdrop = LocalAppBackdrop.current
    val exportedBackdrop = LocalGlassExport.current
    val density = LocalDensity.current
    val resolutionScale = if (glassPerformance) FROST_RESOLUTION_SCALE else GLASS_RESOLUTION_SCALE
    val blurRadiusDp = if (glassPerformance) FROST_BLUR_RADIUS_DP else BLUR_RADIUS_DP
    val blurPx = with(density) { blurRadiusDp.dp.toPx() } * resolutionScale
    val lensHeightPx = with(density) { (LENS_HEIGHT * LENS_MAX_DP).dp.toPx() } * resolutionScale
    val lensAmountPx = with(density) { (LENS_AMOUNT * LENS_MAX_DP).dp.toPx() } * resolutionScale
    val themeTint = if (MaterialTheme.colorScheme.surface.luminance() > 0.5f) {
        Color(0xFFFAFAFA)
    } else {
        Color(0xFF121212)
    }
    val tint = surfaceTint ?: themeTint.copy(alpha = SURFACE_OPACITY)
    val shapeBlock = remember(shape) { { shape } }
    val effects: BackdropEffectScope.() -> Unit = remember(glassPerformance, blurPx, lensHeightPx, lensAmountPx) {
        {
            colorControls(saturation = 1f + 0.5f * VIBRANCY)
            blur(blurPx)
            if (!glassPerformance && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                lens(
                    refractionHeight = lensHeightPx,
                    refractionAmount = lensAmountPx,
                    depthEffect = true,
                    chromaticAberration = true,
                )
            }
        }
    }
    val surface: DrawScope.() -> Unit = remember(tint) { { drawRect(color = tint, size = size) } }
    return drawBackdrop(
        backdrop = backdrop,
        shape = shapeBlock,
        effects = effects,
        highlight = { Highlight.Default },
        shadow = { Shadow.Default },
        onDrawSurface = surface,
        exportedBackdrop = exportedBackdrop,
        backdropScale = resolutionScale,
        frozen = { GlassMotion.nav.frozen() || GlassMotion.scroll.frozen() },
    )
}
