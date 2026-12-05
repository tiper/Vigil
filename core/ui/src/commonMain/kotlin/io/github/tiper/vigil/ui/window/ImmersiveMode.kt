package io.github.tiper.vigil.ui.window

import androidx.compose.runtime.Composable

/** Hides the system bars while in composition, where the platform has them. */
@Composable
expect fun ImmersiveMode()
