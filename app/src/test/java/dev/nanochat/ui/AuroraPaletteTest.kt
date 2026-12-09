package dev.nanochat.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AuroraPaletteTest {
    private fun contrast(a: Color, b: Color): Float {
        val x = a.luminance()
        val y = b.luminance()
        return (maxOf(x, y) + 0.05f) / (minOf(x, y) + 0.05f)
    }

    private fun requireContrast(role: String, fore: Color, back: Color, minimum: Float = 4.5f) {
        val ratio = contrast(fore, back)
        assertTrue("$role: $ratio < $minimum", ratio >= minimum)
    }

    @Test
    fun darkModeKeepsBrandGroundButUsesReadableBlueForActions() {
        val c = auroraColorScheme(dark = true)
        assertEquals(Color(0xFF080C13), c.background)
        assertEquals(Color(0xFFEDF3FF), c.onBackground)
        assertEquals(Color(0xFF3B82F6), c.surfaceTint)
        assertEquals(Color(0xFF263449), c.outlineVariant)
        requireContrast("brand blue on background", c.surfaceTint, c.background, 3f)
    }

    @Test
    fun bothModesPreserveContrastForChatTabsAndStatus() {
        for (dark in listOf(false, true)) {
            val c = auroraColorScheme(dark)
            val prefix = if (dark) "dark" else "light"
            val pairs = mapOf(
                "page" to (c.onBackground to c.background),
                "body" to (c.onSurface to c.surface),
                "muted chat text" to (c.onSurfaceVariant to c.surfaceVariant),
                "raised secondary text" to (c.onSurfaceVariant to c.surfaceContainerHigh),
                "selected tab label" to (c.primary to c.surfaceContainerLow),
                "unselected tab label" to (c.onSurfaceVariant to c.surfaceContainerLow),
                "selected tab icon" to (c.onPrimaryContainer to c.primaryContainer),
                "primary button" to (c.onPrimary to c.primary),
                "user bubble" to (c.onPrimaryContainer to c.primaryContainer),
                "secondary control" to (c.onSecondary to c.secondary),
                "secondary container" to (c.onSecondaryContainer to c.secondaryContainer),
                "ready label" to (c.tertiary to c.surface),
                "ready badge" to (c.onTertiaryContainer to c.tertiaryContainer),
                "error label" to (c.error to c.surface),
                "error message" to (c.onErrorContainer to c.errorContainer),
                "inverted UI" to (c.inverseOnSurface to c.inverseSurface),
            )
            pairs.forEach { (role, pair) -> requireContrast("$prefix $role", pair.first, pair.second) }
            requireContrast("$prefix focus frame", c.primary, c.primaryContainer, minimum = 3f)
            requireContrast("$prefix input outline", c.outline, c.surfaceContainer, minimum = 3f)
        }
    }
}
