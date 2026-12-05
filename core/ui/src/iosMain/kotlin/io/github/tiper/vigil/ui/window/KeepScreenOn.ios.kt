package io.github.tiper.vigil.ui.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import platform.UIKit.UIApplication

private var holds = 0

@Composable
actual fun KeepScreenOn() {
    DisposableEffect(Unit) {
        holds++
        UIApplication.sharedApplication.idleTimerDisabled = true
        onDispose { if (--holds == 0) UIApplication.sharedApplication.idleTimerDisabled = false }
    }
}
