package io.github.tiper.vigil.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.sp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class VigilThemeTest {
    @Test
    fun leavesNothingInMaterialsPurple() {
        listOf(LightColors to lightColorScheme(), DarkColors to darkColorScheme()).forEach { (ours, stock) ->
            stock.tinted().zip(ours.tinted()).forEach { (theirs, our) ->
                assertNotEquals(theirs.second, our.second, our.first)
            }
        }
    }

    @Test
    fun keepsTextReadable() {
        listOf(LightColors, DarkColors).forEach { colors ->
            mapOf(
                "primary on background" to (colors.primary to colors.background),
                "primary on menus" to (colors.primary to colors.surfaceContainerHigh),
                "onPrimary" to (colors.onPrimary to colors.primary),
                "onPrimaryContainer" to (colors.onPrimaryContainer to colors.primaryContainer),
                "onSecondaryContainer" to (colors.onSecondaryContainer to colors.secondaryContainer),
                "onSurface" to (colors.onSurface to colors.surfaceContainerHighest),
                "onSurfaceVariant" to (colors.onSurfaceVariant to colors.surfaceContainerHighest),
                "inverseOnSurface" to (colors.inverseOnSurface to colors.inverseSurface),
                "inversePrimary" to (colors.inversePrimary to colors.inverseSurface),
                "on amber" to (VigilColors.OnAmber to VigilColors.Amber),
            ).forEach { (name, pair) -> assertTrue(contrast(pair.first, pair.second) >= 4.5f, "$name: ${contrast(pair.first, pair.second)}") }
        }
    }

    /** The focus ring is as often around a picture as on the app's own background. */
    @Test
    fun keepsTheFocusRingVisibleOnPicturesAndPages() {
        listOf(LightColors, DarkColors).forEach { colors ->
            assertTrue(contrast(colors.tertiary, colors.background) >= 3f)
            assertTrue(contrast(colors.tertiary, Color.Black) >= 3f)
        }
    }

    @Test
    fun dropsRobotosSpacingForOtherTypefaces() {
        assertEquals(0.sp, vigilTypography(spacedForRoboto = false).bodyLarge.letterSpacing)
        assertNotEquals(0.sp, vigilTypography(spacedForRoboto = true).bodyLarge.letterSpacing)
    }

    private fun contrast(a: Color, b: Color): Float {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (light + 0.05f) / (dark + 0.05f)
    }

    /** The roles Material tints with its own purple. */
    private fun ColorScheme.tinted() = listOf(
        "primary" to primary, "primaryContainer" to primaryContainer, "inversePrimary" to inversePrimary,
        "secondary" to secondary, "secondaryContainer" to secondaryContainer,
        "tertiary" to tertiary, "tertiaryContainer" to tertiaryContainer,
        "background" to background, "onBackground" to onBackground, "surface" to surface, "onSurface" to onSurface,
        "surfaceVariant" to surfaceVariant, "onSurfaceVariant" to onSurfaceVariant, "surfaceTint" to surfaceTint,
        "inverseSurface" to inverseSurface, "inverseOnSurface" to inverseOnSurface,
        "surfaceBright" to surfaceBright, "surfaceDim" to surfaceDim,
        "surfaceContainerLow" to surfaceContainerLow, "surfaceContainer" to surfaceContainer,
        "surfaceContainerHigh" to surfaceContainerHigh, "surfaceContainerHighest" to surfaceContainerHighest,
        "outline" to outline, "outlineVariant" to outlineVariant,
    )
}
