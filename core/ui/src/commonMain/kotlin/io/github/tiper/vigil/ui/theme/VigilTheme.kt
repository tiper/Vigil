package io.github.tiper.vigil.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

private val Amber = Color(0xFFFFB300)
private val DeepAmber = Color(0xFF8A5A00)

private val DarkColors = darkColorScheme(
    primary = Amber,
    onPrimary = Color(0xFF2B1D00),
    primaryContainer = Color(0xFF5C3F00),
    onPrimaryContainer = Color(0xFFFFDEA6),
    secondaryContainer = Color(0xFF3D3428),
    onSecondaryContainer = Color(0xFFF5E0C3),
    background = Color(0xFF0E0E0F),
    surface = Color(0xFF0E0E0F),
    surfaceVariant = Color(0xFF2A2A2C),
    onSurfaceVariant = Color(0xFFC8C6C2),
    surfaceContainerLowest = Color(0xFF0A0A0B),
    surfaceContainerLow = Color(0xFF161617),
    surfaceContainer = Color(0xFF1B1B1D),
    surfaceContainerHigh = Color(0xFF252527),
    surfaceContainerHighest = Color(0xFF303032),
    outline = Color(0xFF8E8C88),
    outlineVariant = Color(0xFF3A3A3C),
)

private val LightColors = lightColorScheme(
    primary = DeepAmber,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFDEA6),
    onPrimaryContainer = Color(0xFF2B1D00),
    secondaryContainer = Color(0xFFF5E0C3),
    onSecondaryContainer = Color(0xFF261A04),
    background = Color(0xFFFBFAF8),
    surface = Color(0xFFFBFAF8),
    surfaceVariant = Color(0xFFEDEBE7),
    onSurfaceVariant = Color(0xFF4A4843),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF6F4F1),
    surfaceContainer = Color(0xFFF1EFEB),
    surfaceContainerHigh = Color(0xFFEBE9E5),
    surfaceContainerHighest = Color(0xFFE5E3DF),
    outline = Color(0xFF7A7873),
    outlineVariant = Color(0xFFD6D4CF),
)

private val VigilShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/** Material's type, with headings a little firmer: this app is mostly pictures and short labels. */
private val VigilTypography = Typography().run {
    copy(
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = titleSmall.copy(fontWeight = FontWeight.SemiBold),
    )
}

/** Colours that mean the same in light and dark, mostly over a picture. */
object VigilColors {
    val Live = Color(0xFF34C759)
    val Waiting = Color(0xFFFFB300)
    val Record = Color(0xFFFF453A)

    /** A light that's on, like a torch's. */
    val Light = Color(0xFFFFD60A)

    /** Behind anything on top of a picture. */
    val Scrim = Color.Black.copy(alpha = 0.6f)

    /** The same, behind a control that's off or busy. */
    val ScrimFaint = Color.Black.copy(alpha = 0.3f)
}

@Composable
fun VigilTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        shapes = VigilShapes,
        typography = VigilTypography,
        content = content,
    )
}
