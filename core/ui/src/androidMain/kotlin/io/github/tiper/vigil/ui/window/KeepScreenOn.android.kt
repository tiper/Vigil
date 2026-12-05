package io.github.tiper.vigil.ui.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView

private var holds = 0

@Composable
actual fun KeepScreenOn() {
    val view = LocalView.current
    DisposableEffect(view) {
        holds++
        view.keepScreenOn = true
        onDispose { if (--holds == 0) view.keepScreenOn = false }
    }
}
