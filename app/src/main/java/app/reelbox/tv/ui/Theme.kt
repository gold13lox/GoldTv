package app.reelbox.tv.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.reelbox.tv.data.AppSettings

data class Appearance(val cardScale: Float = 1f, val showRatings: Boolean = true)

val LocalAppearance = staticCompositionLocalOf { Appearance() }

/** Brand gold: the default accent, and the colour of the GoldTv wordmark. */
const val GOLD_ACCENT = 0xFFF2C24B

val ACCENTS = listOf(
    GOLD_ACCENT to "Gold", 0xFFE50914 to "Red", 0xFF1F80E0 to "Blue", 0xFF00A86B to "Green", 0xFFF5A623 to "Amber",
    0xFF9B51E0 to "Purple", 0xFFFF4F9A to "Pink", 0xFF00BCD4 to "Teal", 0xFFFFFFFF to "White",
)
val FONTS = listOf("sans" to "Sans", "serif" to "Serif", "mono" to "Mono", "condensed" to "Condensed")

/**
 * GoldTv design tokens. Warm near-black layers (like a dim room lit by the screen), one gold accent,
 * thin focus rings. Screens should take colours, radii and spacing from here so they stay consistent.
 */
object GoldTokens {
    // ---- Surfaces: warm near-black, from the back of the room to the front ----
    val Ink = Color(0xFF0B0A08)          // app background
    val Panel = Color(0xFF12100C)        // side panels, rail
    val Raised = Color(0xFF1B1813)       // cards, rows that need a body
    val Elevated = Color(0xFF24201A)     // dialogs
    val Glass = Color(0xE6100E0B)        // translucent panel over video
    val GlassLight = Color(0xB3100E0B)   // lighter scrim over video
    val Line = Color(0x1FFFE9C2)         // hairline dividers and frames
    val LineStrong = Color(0x33FFE9C2)

    // ---- Text ----
    val TextHi = Color(0xFFF5EFE3)       // warm white
    val TextDim = Color(0xFFB5AC9A)
    val TextFaint = Color(0xFF857C6C)

    // ---- Brand gold (the app icon's gradient) ----
    val Gold = Color(GOLD_ACCENT)
    val GoldLight = Color(0xFFFFF1B8)
    val GoldMid = Color(0xFFF6CF5A)
    val GoldDeep = Color(0xFFD99A1E)
    val goldBrush: Brush = Brush.linearGradient(listOf(GoldLight, GoldMid, GoldDeep))
    /** Soft warm light from the top-left corner of the screen, behind everything. */
    val glow: Brush = Brush.radialGradient(
        0f to Color(0x2EF6CF5A), 0.45f to Color(0x0DD99A1E), 1f to Color.Transparent,
        center = androidx.compose.ui.geometry.Offset(0f, 0f), radius = 1400f,
    )

    // ---- Focus ----
    val FocusRing = 2.dp
    val FocusHalo = 8.dp
    const val FocusHaloAlpha = 0.22f
    const val FocusFillAlpha = 0.16f

    // ---- Shape ----
    val RadiusS = 6.dp
    val RadiusM = 10.dp
    val RadiusL = 16.dp
    val ShapeS = RoundedCornerShape(RadiusS)
    val ShapeM = RoundedCornerShape(RadiusM)
    val ShapeL = RoundedCornerShape(RadiusL)
    val Pill = RoundedCornerShape(50)

    // ---- Spacing ----
    val Gutter = 40.dp      // screen edge to content
    val Gap = 14.dp         // between cards
    val GapS = 8.dp

    /** Fill for a focused row: the accent glowing through the panel, text stays warm white. */
    fun focusFill(accent: Color): Color = accent.copy(alpha = FocusFillAlpha)

    /** Fill for a focused button or chip: the gold gradient, or a light-to-deep version of another accent. */
    fun accentBrush(accent: Color): Brush =
        if (accent == Gold) Brush.horizontalGradient(listOf(GoldLight, GoldMid, GoldDeep))
        else Brush.horizontalGradient(listOf(lerp(accent, Color.White, 0.35f), accent, lerp(accent, Color.Black, 0.15f)))

    /** Readable text colour on top of the accent. */
    fun onAccent(accent: Color): Color = if (accent.luminance() > 0.4f) Ink else Color.White
}

/** The current text style with tabular (fixed-width) figures, so channel numbers and counts line up. */
val TabularNumbers: TextStyle
    @Composable @ReadOnlyComposable get() = LocalTextStyle.current.copy(fontFeatureSettings = "tnum")

@Composable
fun ReelboxTheme(settings: AppSettings, content: @Composable () -> Unit) {
    val accent = Color(settings.accent)
    val colors = darkColorScheme(
        primary = accent,
        onPrimary = GoldTokens.onAccent(accent),
        secondary = accent,
        onSecondary = GoldTokens.onAccent(accent),
        tertiary = GoldTokens.GoldLight,
        background = GoldTokens.Ink,
        onBackground = GoldTokens.TextHi,
        surface = GoldTokens.Panel,
        onSurface = GoldTokens.TextHi,
        surfaceVariant = GoldTokens.Raised,
        onSurfaceVariant = GoldTokens.TextDim,
        outline = GoldTokens.LineStrong,
        outlineVariant = GoldTokens.Line,
    )
    val family = when (settings.fontFamily) {
        "serif" -> FontFamily.Serif
        "mono" -> FontFamily.Monospace
        // Roboto Condensed ships with Android (4.1+), so no font file is needed.
        "condensed" -> FontFamily(android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.NORMAL))
        else -> FontFamily.Default
    }
    val base = Typography()
    // Tuned for 10-ft viewing: a clear step between levels, headings slightly tighter, body a touch looser.
    // Body styles use a line height relative to the font size (em), because Text(fontSize = 11.sp) inherits
    // bodyLarge: a fixed 24sp line made small lines tall and crowded fixed-height rows (channel list).
    fun TextStyle.f(size: Int? = null, weight: FontWeight? = null, tracking: Double? = null, line: TextUnit? = null) = copy(
        fontFamily = family,
        fontSize = size?.sp ?: fontSize,
        fontWeight = weight ?: fontWeight,
        letterSpacing = tracking?.sp ?: letterSpacing,
        lineHeight = line ?: lineHeight,
    )
    val typography = Typography(
        displayLarge = base.displayLarge.f(weight = FontWeight.Bold, tracking = -1.2),
        displayMedium = base.displayMedium.f(weight = FontWeight.Bold, tracking = -1.0),
        displaySmall = base.displaySmall.f(weight = FontWeight.Bold, tracking = -0.8),
        headlineLarge = base.headlineLarge.f(size = 34, weight = FontWeight.Bold, tracking = -0.7, line = 40.sp),
        headlineMedium = base.headlineMedium.f(size = 28, weight = FontWeight.Bold, tracking = -0.5, line = 34.sp),
        headlineSmall = base.headlineSmall.f(size = 24, weight = FontWeight.SemiBold, tracking = -0.4, line = 30.sp),
        titleLarge = base.titleLarge.f(size = 21, weight = FontWeight.SemiBold, tracking = -0.25, line = 27.sp),
        titleMedium = base.titleMedium.f(size = 17, weight = FontWeight.SemiBold, tracking = -0.1, line = 23.sp),
        titleSmall = base.titleSmall.f(size = 14, weight = FontWeight.SemiBold, tracking = 0.0, line = 1.3.em),
        bodyLarge = base.bodyLarge.f(size = 16, tracking = 0.15, line = 1.35.em),
        bodyMedium = base.bodyMedium.f(size = 14, tracking = 0.15, line = 1.35.em),
        bodySmall = base.bodySmall.f(size = 12, tracking = 0.2, line = 1.35.em),
        labelLarge = base.labelLarge.f(weight = FontWeight.SemiBold, tracking = 0.2),
        labelMedium = base.labelMedium.f(tracking = 0.3),
        labelSmall = base.labelSmall.f(tracking = 0.3),
    )
    val shapes = Shapes(
        extraSmall = RoundedCornerShape(4.dp),
        small = GoldTokens.ShapeS,
        medium = GoldTokens.ShapeM,
        large = GoldTokens.ShapeL,
        extraLarge = RoundedCornerShape(24.dp),
    )
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(density.density, density.fontScale * settings.fontScale),
        LocalAppearance provides Appearance(settings.cardScale, settings.showRatingsOnCards),
    ) {
        MaterialTheme(colorScheme = colors, typography = typography, shapes = shapes) {
            CompositionLocalProvider(LocalContentColor provides GoldTokens.TextHi, content = content)
        }
    }
}
