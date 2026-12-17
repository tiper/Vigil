package io.github.tiper.vigil.ui.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/** Puts [content] over everything, open dialogs included, under the system's bars too. Nothing but the app takes it away. */
@Composable
expect fun Cover(content: @Composable () -> Unit)

/**
 * Whether a [Cover] is over this. A platform's own control drawn on top of everything, as iOS ones can be,
 * has to go by itself.
 */
val LocalCovered = staticCompositionLocalOf { false }
