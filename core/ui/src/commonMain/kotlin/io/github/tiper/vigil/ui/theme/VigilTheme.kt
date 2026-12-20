package io.github.tiper.vigil.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Ink = Color(0xFF1F1B13)

internal val DarkColors = darkColorScheme(
    primary = VigilColors.Amber,
    onPrimary = VigilColors.OnAmber,
    primaryContainer = Color(0xFF5C3F00),
    onPrimaryContainer = Color(0xFFFFDEA6),
    inversePrimary = Color(0xFF7A4F00),
    secondary = Color(0xFFD9C6A5),
    onSecondary = Color(0xFF2E2411),
    secondaryContainer = Color(0xFF3D3428),
    onSecondaryContainer = Color(0xFFF5E0C3),
    tertiary = VigilColors.Amber,
    onTertiary = VigilColors.OnAmber,
    tertiaryContainer = Color(0xFF5C3F00),
    onTertiaryContainer = Color(0xFFFFDEA6),
    background = Color(0xFF0E0E0F),
    onBackground = Color(0xFFEDEAE4),
    surface = Color(0xFF0E0E0F),
    onSurface = Color(0xFFEDEAE4),
    surfaceVariant = Color(0xFF2A2A2C),
    onSurfaceVariant = Color(0xFFC8C6C2),
    surfaceTint = VigilColors.Amber,
    inverseSurface = Color(0xFFEDEAE4),
    inverseOnSurface = Ink,
    surfaceBright = Color(0xFF38383A),
    surfaceDim = Color(0xFF0E0E0F),
    surfaceContainerLowest = Color(0xFF0A0A0B),
    surfaceContainerLow = Color(0xFF161617),
    surfaceContainer = Color(0xFF1B1B1D),
    surfaceContainerHigh = Color(0xFF252527),
    surfaceContainerHighest = Color(0xFF303032),
    outline = Color(0xFF8E8C88),
    outlineVariant = Color(0xFF3A3A3C),
)

/**
 * Amber is unreadable as text on white. So here `primary`, which Material writes with, is amber dark
 * enough to read, and tells what can be pressed from what can't; the controls are filled with
 * [VigilColors.Amber] itself.
 */
internal val LightColors = lightColorScheme(
    primary = Color(0xFF8A5200),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE3AD),
    onPrimaryContainer = VigilColors.OnAmber,
    inversePrimary = VigilColors.Amber,
    secondary = Color(0xFF5E5646),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFFFE9C2),
    onSecondaryContainer = Color(0xFF261A04),
    // Amber dark enough for a line on white, and light enough for one on a picture.
    tertiary = Color(0xFFB26F00),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE3AD),
    onTertiaryContainer = VigilColors.OnAmber,
    background = Color(0xFFFDFCFA),
    onBackground = Ink,
    surface = Color(0xFFFDFCFA),
    onSurface = Ink,
    surfaceVariant = Color(0xFFF1EFEB),
    onSurfaceVariant = Color(0xFF57544D),
    surfaceTint = Color(0xFF8A5200),
    inverseSurface = Color(0xFF2E2B25),
    inverseOnSurface = Color(0xFFF7F4EE),
    surfaceBright = Color(0xFFFDFCFA),
    surfaceDim = Color(0xFFE3E0DA),
    surfaceContainerLowest = Color.White,
    surfaceContainerLow = Color(0xFFF9F7F4),
    surfaceContainer = Color(0xFFF6F4F0),
    surfaceContainerHigh = Color(0xFFF3F1EC),
    surfaceContainerHighest = Color(0xFFF0EDE8),
    outline = Color(0xFF7A7873),
    outlineVariant = Color(0xFFDDDAD4),
)

private val VigilShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

/**
 * Material's type, with headings a little firmer: this app is mostly pictures and short labels.
 * Its letter spacing is made for Roboto, so it stays only where that's the typeface: not on [Apple's][isApplePhone].
 */
internal fun vigilTypography(spacedForRoboto: Boolean): Typography = Typography().run {
    if (spacedForRoboto) this else copy(
        displayLarge = displayLarge.copy(letterSpacing = 0.sp),
        displayMedium = displayMedium.copy(letterSpacing = 0.sp),
        displaySmall = displaySmall.copy(letterSpacing = 0.sp),
        headlineLarge = headlineLarge.copy(letterSpacing = 0.sp),
        headlineMedium = headlineMedium.copy(letterSpacing = 0.sp),
        headlineSmall = headlineSmall.copy(letterSpacing = 0.sp),
        titleLarge = titleLarge.copy(letterSpacing = 0.sp),
        titleMedium = titleMedium.copy(letterSpacing = 0.sp),
        titleSmall = titleSmall.copy(letterSpacing = 0.sp),
        bodyLarge = bodyLarge.copy(letterSpacing = 0.sp),
        bodyMedium = bodyMedium.copy(letterSpacing = 0.sp),
        bodySmall = bodySmall.copy(letterSpacing = 0.sp),
        labelLarge = labelLarge.copy(letterSpacing = 0.sp),
        labelMedium = labelMedium.copy(letterSpacing = 0.sp),
        labelSmall = labelSmall.copy(letterSpacing = 0.sp),
    )
}.run {
    copy(
        headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold),
        headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold),
        titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        titleSmall = titleSmall.copy(fontWeight = FontWeight.SemiBold),
    )
}

/** Whether this is an iPhone or iPad, whose people know their own back button, switch and type. */
expect val isApplePhone: Boolean

private val VigilTypography = vigilTypography(spacedForRoboto = !isApplePhone)

/** Colours that mean the same in light and dark, mostly over a picture. */
object VigilColors {
    /** What to press, what's on, and what to look at. Never text on a light background. */
    val Amber = Color(0xFFFFB300)
    val OnAmber = Color(0xFF2B1D00)

    val Live = Color(0xFF34C759)
    val Waiting = Color(0xFFFFB300)
    val Record = Color(0xFFFF453A)

    /** A light that's on, like a torch's. */
    val Light = Color(0xFFFFD60A)

    /** Behind anything on top of a picture. */
    val Scrim = Color.Black.copy(alpha = 0.6f)

    /** Behind a control on a picture. Not black, which would be lost on the black beside a picture that doesn't fill the screen. */
    val Control = Color(0xBF3A3A3C)

    /** The same, for one that's off or busy. */
    val ControlFaint = Color(0x663A3A3C)
}

@Composable
fun VigilTheme(darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (darkTheme) DarkColors else LightColors
    MaterialTheme(colorScheme = colors, shapes = VigilShapes, typography = VigilTypography) {
        // Found with a keyboard or a remote, a button gets the same amber as everything else.
        val focus = RippleConfiguration.Focus.InsetRing(outerStrokeColor = colors.tertiary, innerStrokeColor = colors.surface)
        CompositionLocalProvider(LocalRippleConfiguration provides RippleConfiguration(focus), content = content)
    }
}
