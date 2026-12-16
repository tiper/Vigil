package io.github.tiper.vigil.ui.input

import androidx.compose.runtime.Composable
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.platform.LocalInputModeManager

@Composable
internal actual fun startsOnKeys(): Boolean = LocalInputModeManager.current.inputMode == InputMode.Keyboard
