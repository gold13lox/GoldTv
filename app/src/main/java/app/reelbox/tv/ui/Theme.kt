package app.reelbox.tv.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import app.reelbox.tv.data.AppSettings

data class Appearance(val cardScale: Float = 1f, val showRatings: Boolean = true)

val LocalAppearance = staticCompositionLocalOf { Appearance() }

val ACCENTS = listOf(
    0xFFE50914 to "Red", 0xFF1F80E0 to "Blue", 0xFF00A86B to "Green", 0xFFF5A623 to "Amber",
    0xFF9B51E0 to "Purple", 0xFFFF4F9A to "Pink", 0xFF00BCD4 to "Teal", 0xFFFFFFFF to "White",
)
val FONTS = listOf("sans" to "Sans", "serif" to "Serif", "mono" to "Mono", "condensed" to "Condensed")

@Composable
fun ReelboxTheme(settings: AppSettings, content: @Composable () -> Unit) {
    val accent = Color(settings.accent)
    val colors = darkColorScheme(
        primary = accent,
        onPrimary = if (settings.accent == 0xFFFFFFFF) Color.Black else Color.White,
        background = Color(0xFF0B0B0F),
        onBackground = Color.White,
        surface = Color(0xFF15151B),
        onSurface = Color.White,
        surfaceVariant = Color(0xFF22222A),
    )
    val family = when (settings.fontFamily) {
        "serif" -> FontFamily.Serif
        "mono" -> FontFamily.Monospace
        "condensed" -> FontFamily.SansSerif // swap in your own font file here for a true condensed face
        else -> FontFamily.Default
    }
    val base = Typography()
    fun TextStyle.f() = copy(fontFamily = family)
    val typography = Typography(
        displayLarge = base.displayLarge.f(), displayMedium = base.displayMedium.f(), displaySmall = base.displaySmall.f(),
        headlineLarge = base.headlineLarge.f(), headlineMedium = base.headlineMedium.f(), headlineSmall = base.headlineSmall.f(),
        titleLarge = base.titleLarge.f(), titleMedium = base.titleMedium.f(), titleSmall = base.titleSmall.f(),
        bodyLarge = base.bodyLarge.f(), bodyMedium = base.bodyMedium.f(), bodySmall = base.bodySmall.f(),
        labelLarge = base.labelLarge.f(), labelMedium = base.labelMedium.f(), labelSmall = base.labelSmall.f(),
    )
    val density = LocalDensity.current
    CompositionLocalProvider(
        LocalDensity provides Density(density.density, density.fontScale * settings.fontScale),
        LocalAppearance provides Appearance(settings.cardScale, settings.showRatingsOnCards),
    ) {
        MaterialTheme(colorScheme = colors, typography = typography, content = content)
    }
}
