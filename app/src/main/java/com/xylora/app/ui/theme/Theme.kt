package com.xylora.app.ui.theme

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.View
import android.view.Window
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import com.xylora.app.R
import com.xylora.app.data.prefs.AppSettings

/**
 * ReChord's black-and-white palette, adapted for Vitreo. Pure black canvas,
 * white primary, Apple-style grey steps. `VPalette` keeps its old names so every
 * screen automatically inherits the redesign.
 */
object VPalette {
    val Bg = Color(0xFF000000)
    val BgAmoled = Color(0xFF000000)
    val Surface = Color(0xFF0D0D0F)
    val SurfaceElevated = Color(0xFF141416)
    val SurfaceHigh = Color(0xFF1C1C1E)
    val Outline = Color(0x24FFFFFF)
    val OutlineSoft = Color(0x12FFFFFF)
    val EdgeLight = Color(0x33FFFFFF)
    val EdgeShade = Color(0x0AFFFFFF)
    val Accent = Color(0xFFFFFFFF)
    val AccentPressed = Color(0xFFD1D1D6)
    val AccentSoft = Color(0x1FFFFFFF)
    val OnAccent = Color(0xFF000000)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFA1A1A6)
    val TextTertiary = Color(0xFF6E6E73)
    val Success = Color(0xFF30D158)
    val Warning = Color(0xFFFFD60A)
    val Info = Color(0xFF64D2FF)
    val Live = Color(0xFFFF453A)
    val ScrimTop = Color(0xCC000000)
    val ScrimBottom = Color(0xE6000000)
    val Skeleton = Color(0xFF161618)
}

@Immutable
data class VitreoAccent(val primary: Color, val soft: Color, val name: String) {
    /** Text and icon color on a solid accent fill: black on light accents, white on dark ones. */
    val onPrimary: Color get() = if (primary.luminance() > 0.35f) Color.Black else Color.White
}

val LocalVitreoAccent = staticCompositionLocalOf { VitreoAccent(VPalette.Accent, VPalette.AccentSoft, "white") }

fun accentFor(name: String): VitreoAccent = when (name.lowercase()) {
    "blue" -> VitreoAccent(Color(0xFF0A84FF), Color(0x290A84FF), "blue")
    "violet" -> VitreoAccent(Color(0xFFBF5AF2), Color(0x29BF5AF2), "violet")
    "green" -> VitreoAccent(Color(0xFF30D158), Color(0x2930D158), "green")
    "orange" -> VitreoAccent(Color(0xFFFF9F0A), Color(0x29FF9F0A), "orange")
    "pink" -> VitreoAccent(Color(0xFFFF375F), Color(0x29FF375F), "pink")
    else -> VitreoAccent(VPalette.Accent, VPalette.AccentSoft, "white")
}

/** Runtime glass preference snapshot, provided from the root theme. */
@Immutable
data class VitreoGlassSettings(
    val liquidGlass: Boolean = true,
    val glassPerformance: Boolean = false,
    val reduceDynamicBlur: Boolean = false,
    val reducedMotion: Boolean = false,
)

val LocalVitreoGlass = staticCompositionLocalOf { VitreoGlassSettings() }

object VShapes {
    val Small = RoundedCornerShape(10.dp)
    val Medium = RoundedCornerShape(16.dp)
    val Large = RoundedCornerShape(22.dp)
    val XLarge = RoundedCornerShape(30.dp)
    val Pill = RoundedCornerShape(100.dp)
}

/**
 * Lightweight glass pane used across ordinary cards. Matches the liquid-glass tint
 * (translucent surface + directional hairline) without paying for a backdrop capture.
 */
fun Modifier.glass(shape: Shape = VShapes.Large, color: Color = VPalette.SurfaceElevated.copy(alpha = 0.72f)): Modifier =
    clip(shape)
        .background(color)
        .border(1.dp, Brush.verticalGradient(listOf(VPalette.EdgeLight, VPalette.EdgeShade)), shape)

val SFProDisplay = FontFamily(
    Font(R.font.sf_pro_display_regular, FontWeight.W400),
    Font(R.font.sf_pro_display_regular, FontWeight.W500),
    Font(R.font.sf_pro_display_medium, FontWeight.W600),
    Font(R.font.sf_pro_display_semibold, FontWeight.W700),
    Font(R.font.sf_pro_display_bold, FontWeight.W800),
)

private val VT = Typography(
    displayLarge = TextStyle(fontWeight = FontWeight.W800, fontSize = 34.sp, lineHeight = 40.sp, letterSpacing = (-0.5).sp),
    displayMedium = TextStyle(fontWeight = FontWeight.W800, fontSize = 28.sp, lineHeight = 34.sp, letterSpacing = (-0.5).sp),
    displaySmall = TextStyle(fontWeight = FontWeight.W700, fontSize = 24.sp, lineHeight = 30.sp, letterSpacing = (-0.35).sp),
    headlineLarge = TextStyle(fontWeight = FontWeight.W800, fontSize = 30.sp, lineHeight = 36.sp, letterSpacing = (-0.4).sp),
    headlineMedium = TextStyle(fontWeight = FontWeight.W700, fontSize = 22.sp, lineHeight = 28.sp, letterSpacing = (-0.25).sp),
    headlineSmall = TextStyle(fontWeight = FontWeight.W700, fontSize = 18.sp, lineHeight = 24.sp, letterSpacing = (-0.15).sp),
    titleLarge = TextStyle(fontWeight = FontWeight.W700, fontSize = 20.sp, lineHeight = 25.sp, letterSpacing = (-0.2).sp),
    titleMedium = TextStyle(fontWeight = FontWeight.W600, fontSize = 16.sp, lineHeight = 21.sp, letterSpacing = 0.05.sp),
    titleSmall = TextStyle(fontWeight = FontWeight.W600, fontSize = 14.sp, lineHeight = 19.sp, letterSpacing = 0.05.sp),
    bodyLarge = TextStyle(fontWeight = FontWeight.W400, fontSize = 16.sp, lineHeight = 22.sp, letterSpacing = 0.2.sp),
    bodyMedium = TextStyle(fontWeight = FontWeight.W400, fontSize = 14.sp, lineHeight = 20.sp, letterSpacing = 0.3.sp),
    bodySmall = TextStyle(fontWeight = FontWeight.W400, fontSize = 12.sp, lineHeight = 17.sp, letterSpacing = 0.25.sp),
    labelLarge = TextStyle(fontWeight = FontWeight.W600, fontSize = 14.sp, lineHeight = 18.sp, letterSpacing = 0.1.sp),
    labelMedium = TextStyle(fontWeight = FontWeight.W600, fontSize = 12.sp, lineHeight = 16.sp, letterSpacing = 0.25.sp),
    labelSmall = TextStyle(fontWeight = FontWeight.W600, fontSize = 11.sp, lineHeight = 14.sp, letterSpacing = 0.3.sp),
).let { base ->
    Typography(
        displayLarge = base.displayLarge.copy(fontFamily = SFProDisplay),
        displayMedium = base.displayMedium.copy(fontFamily = SFProDisplay),
        displaySmall = base.displaySmall.copy(fontFamily = SFProDisplay),
        headlineLarge = base.headlineLarge.copy(fontFamily = SFProDisplay),
        headlineMedium = base.headlineMedium.copy(fontFamily = SFProDisplay),
        headlineSmall = base.headlineSmall.copy(fontFamily = SFProDisplay),
        titleLarge = base.titleLarge.copy(fontFamily = SFProDisplay),
        titleMedium = base.titleMedium.copy(fontFamily = SFProDisplay),
        titleSmall = base.titleSmall.copy(fontFamily = SFProDisplay),
        bodyLarge = base.bodyLarge.copy(fontFamily = SFProDisplay),
        bodyMedium = base.bodyMedium.copy(fontFamily = SFProDisplay),
        bodySmall = base.bodySmall.copy(fontFamily = SFProDisplay),
        labelLarge = base.labelLarge.copy(fontFamily = SFProDisplay),
        labelMedium = base.labelMedium.copy(fontFamily = SFProDisplay),
        labelSmall = base.labelSmall.copy(fontFamily = SFProDisplay),
    )
}

private val VShapesM3 = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(30.dp)
)

private val DarkColors = darkColorScheme(
    primary = Color.White,
    onPrimary = Color.Black,
    primaryContainer = Color(0xFF2C2C2E),
    onPrimaryContainer = Color.White,
    secondary = Color(0xFFD1D1D6),
    onSecondary = Color.Black,
    secondaryContainer = Color(0xFF242426),
    onSecondaryContainer = Color.White,
    tertiary = Color(0xFFAEAEB2),
    onTertiary = Color.Black,
    tertiaryContainer = Color(0xFF1C1C1E),
    onTertiaryContainer = Color.White,
    background = Color.Black,
    onBackground = Color.White,
    surface = Color(0xFF0D0D0F),
    onSurface = Color.White,
    surfaceVariant = Color(0xFF1C1C1E),
    onSurfaceVariant = Color(0xFF8E8E93),
    surfaceContainerLowest = Color.Black,
    surfaceContainerLow = Color(0xFF0D0D0F),
    surfaceContainer = Color(0xFF141416),
    surfaceContainerHigh = Color(0xFF1C1C1E),
    surfaceContainerHighest = Color(0xFF242426),
    outline = Color(0xFF2C2C2E),
    error = Color(0xFFFF453A),
    onError = Color.White,
)

private val AmoledColors = DarkColors.copy(
    surface = Color.Black,
    surfaceVariant = Color.Black,
    surfaceContainer = Color.Black,
    surfaceContainerLow = Color.Black,
    surfaceContainerLowest = Color.Black,
    surfaceContainerHigh = Color.Black,
    surfaceContainerHighest = Color.Black,
    surfaceDim = Color.Black,
    surfaceBright = Color.Black,
)

@Composable
fun VitreoTheme(settings: AppSettings? = null, content: @Composable () -> Unit) {
    val accent = accentFor(settings?.themeAccent ?: "white")
    val dark = true
    val scheme = if (settings?.amoled == true) AmoledColors else DarkColors
    val glass = VitreoGlassSettings(
        liquidGlass = settings?.liquidGlass ?: true,
        glassPerformance = settings?.glassPerformance ?: false,
        reduceDynamicBlur = settings?.reduceDynamicBlur ?: false,
        reducedMotion = settings?.reducedMotion ?: false,
    )
    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = findWindow(view) ?: return@SideEffect
            WindowCompat.setDecorFitsSystemWindows(window, false)
            @Suppress("DEPRECATION")
            run {
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
            }
            // ReChord dark theme is always white glyphs on black.
            WindowCompat.getInsetsController(window, view).isAppearanceLightStatusBars = !dark
            WindowCompat.getInsetsController(window, view).isAppearanceLightNavigationBars = !dark
        }
    }
    CompositionLocalProvider(
        LocalVitreoAccent provides accent,
        LocalVitreoGlass provides glass,
    ) {
        MaterialTheme(
            colorScheme = scheme,
            typography = VT,
            shapes = VShapesM3,
            content = content
        )
    }
}

/** Draws status/navigation bar glyphs light or dark to match the surface under them. */
@Composable
fun SystemBarIcons(dark: Boolean) {
    val view = LocalView.current
    if (view.isInEditMode) return
    val window = findWindow(view) ?: return
    SideEffect {
        WindowCompat.getInsetsController(window, view).apply {
            isAppearanceLightStatusBars = dark
            isAppearanceLightNavigationBars = dark
        }
    }
}

fun findWindow(view: View): Window? {
    var context: Context? = view.context
    while (context is ContextWrapper) {
        if (context is Activity) return context.window
        context = context.baseContext
    }
    return null
}
