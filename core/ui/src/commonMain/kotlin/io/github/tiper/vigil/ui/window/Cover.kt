package io.github.tiper.vigil.ui.window

import androidx.compose.runtime.Composable

/** Puts [content] over everything, open dialogs included, under the system's bars too. Nothing but the app takes it away. */
@Composable
expect fun Cover(content: @Composable () -> Unit)
