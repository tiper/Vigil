package io.github.tiper.vigil.ui.window

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp

/** A phone on its side is lower than this. */
val SHORT_WINDOW = 480.dp

/** Text this many times its usual size no longer fits where the usual does. */
const val LARGE_TEXT = 1.4f

/** Whether the window is as low as a phone on its side. */
@Composable
fun windowIsShort(): Boolean = LocalWindowInfo.current.containerDpSize.height < SHORT_WINDOW
