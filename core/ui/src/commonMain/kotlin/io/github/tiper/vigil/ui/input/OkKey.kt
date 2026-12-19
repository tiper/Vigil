package io.github.tiper.vigil.ui.input

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.key

/** OK on a remote, or Enter. */
val KeyEvent.isOk: Boolean get() = key == Key.DirectionCenter || key == Key.Enter || key == Key.NumPadEnter
