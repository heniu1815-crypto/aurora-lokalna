package dev.nanochat.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.nanochat.R

/*
 * Zgrane Systemy branding: the website's ink, muted slate, borders and near-black
 * transfer directly. The text/action blues are adapted for their paired surfaces.
 * Keep cool neutrals on large surfaces; accent on focus, links and selection.
 */
private val Light = lightColorScheme(
    primary = Color(0xFF2356AD), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFDEE9FF), onPrimaryContainer = Color(0xFF12366B),
    inversePrimary = Color(0xFF82B4FF),
    secondary = Color(0xFF455772), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE6EDF8), onSecondaryContainer = Color(0xFF24364F),
    tertiary = Color(0xFF176247), onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFDAF3E9), onTertiaryContainer = Color(0xFF0C3C2B),
    background = Color(0xFFF6F8FD), onBackground = Color(0xFF172235),
    surface = Color(0xFFF6F8FD), onSurface = Color(0xFF172235),
    surfaceVariant = Color(0xFFEAF0F8), onSurfaceVariant = Color(0xFF455775),
    surfaceTint = Color(0xFF2356AD),
    inverseSurface = Color(0xFF25334B), inverseOnSurface = Color(0xFFF2F6FF),
    error = Color(0xFF9D242A), onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFE3E4), onErrorContainer = Color(0xFF59141B),
    outline = Color(0xFF677998), outlineVariant = Color(0xFFCCD7E7),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFFFFFFFF), surfaceDim = Color(0xFFDCE4F1),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF0F4FA),
    surfaceContainer = Color(0xFFEBF0F8), surfaceContainerHigh = Color(0xFFE4ECF6),
    surfaceContainerHighest = Color(0xFFDAE4F2),
)

private val Dark = darkColorScheme(
    primary = Color(0xFF82B4FF), onPrimary = Color(0xFF102746),
    primaryContainer = Color(0xFF162E50), onPrimaryContainer = Color(0xFFDCEAFF),
    inversePrimary = Color(0xFF2356AD),
    secondary = Color(0xFFABBED9), onSecondary = Color(0xFF14253B),
    secondaryContainer = Color(0xFF202C3D), onSecondaryContainer = Color(0xFFE3EDFF),
    tertiary = Color(0xFF83DDB7), onTertiary = Color(0xFF123A2B),
    tertiaryContainer = Color(0xFF1E4536), onTertiaryContainer = Color(0xFFC6F9E4),
    background = Color(0xFF080C13), onBackground = Color(0xFFEDF3FF),
    surface = Color(0xFF080C13), onSurface = Color(0xFFEDF3FF),
    surfaceVariant = Color(0xFF1A2536), onSurfaceVariant = Color(0xFF9BAAC2),
    surfaceTint = Color(0xFF3B82F6),
    inverseSurface = Color(0xFFEDF3FF), inverseOnSurface = Color(0xFF25334B),
    error = Color(0xFFFFB4B5), onError = Color(0xFF541318),
    errorContainer = Color(0xFF62232E), onErrorContainer = Color(0xFFFFDADA),
    outline = Color(0xFF7386A5), outlineVariant = Color(0xFF263449),
    scrim = Color(0xFF000000),
    surfaceBright = Color(0xFF25344A), surfaceDim = Color(0xFF080C13),
    surfaceContainerLowest = Color(0xFF080C13), surfaceContainerLow = Color(0xFF0D1522),
    surfaceContainer = Color(0xFF111C2C), surfaceContainerHigh = Color(0xFF152236),
    surfaceContainerHighest = Color(0xFF1E2C41),
)

internal fun auroraColorScheme(dark: Boolean) = if (dark) Dark else Light

/** Semantic tokens Material doesn't have a role for. */
@Immutable
data class NanoColors(
    val raised: Color,   // composer, suggestion and action cards: lighter than the page in both themes
    val sendOff: Color,  // send button container while there is nothing to send
)

private val LightExtra = NanoColors(raised = Color(0xFFFFFFFF), sendOff = Color(0xFFE4EAF4))
private val DarkExtra = NanoColors(raised = Color(0xFF111C2C), sendOff = Color(0xFF202C3D))
private val LocalNano = staticCompositionLocalOf { LightExtra }

object Nano {
    val colors: NanoColors @Composable @ReadOnlyComposable get() = LocalNano.current
}

// Type: IBM Plex Sans (OFL), one family, three weights.
private val Plex = FontFamily(
    Font(R.font.plex_regular, FontWeight.Normal),
    Font(R.font.plex_medium, FontWeight.Medium),
    Font(R.font.plex_semibold, FontWeight.SemiBold),
)

private fun style(size: Int, line: Int, weight: FontWeight, tracking: Double = 0.0) =
    TextStyle(fontFamily = Plex, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = tracking.sp)

private val Type = Typography().let { d ->
    val f: (TextStyle) -> TextStyle = { it.copy(fontFamily = Plex) }
    Typography(
        displayLarge = f(d.displayLarge), displayMedium = f(d.displayMedium), displaySmall = f(d.displaySmall),
        headlineLarge = f(d.headlineLarge), headlineMedium = f(d.headlineMedium),
        headlineSmall = style(25, 32, FontWeight.SemiBold, -0.35),   // empty/setup headlines
        titleLarge = style(22, 28, FontWeight.SemiBold, -0.25),
        titleMedium = style(17, 24, FontWeight.SemiBold),            // app bar, section titles
        titleSmall = style(15, 20, FontWeight.SemiBold),             // card titles
        bodyLarge = style(16, 25, FontWeight.Normal),                // messages, input
        bodyMedium = style(14, 20, FontWeight.Normal),               // secondary copy
        bodySmall = style(13, 19, FontWeight.Normal),
        labelLarge = style(14, 20, FontWeight.Medium),               // buttons, suggestions
        labelMedium = style(12, 16, FontWeight.Medium),              // status
        labelSmall = style(11, 16, FontWeight.Medium),
    )
}

object Space {
    val xs = 4.dp; val s = 8.dp; val m = 12.dp; val l = 16.dp; val xl = 24.dp; val xxl = 32.dp
    val content = 620.dp // max reading column; keeps lines < ~80 chars on the unfolded Fold
}

object Shape {
    val bubble = RoundedCornerShape(16.dp, 16.dp, 5.dp, 16.dp) // tail corner bottom-end
    val field = RoundedCornerShape(16.dp)
    val card = RoundedCornerShape(10.dp)
}

@Composable
fun NanoTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalNano provides if (dark) DarkExtra else LightExtra) {
        MaterialTheme(
            colorScheme = auroraColorScheme(dark),
            typography = Type,
            shapes = Shapes(small = RoundedCornerShape(8.dp), medium = Shape.card, large = RoundedCornerShape(20.dp)),
            content = content,
        )
    }
