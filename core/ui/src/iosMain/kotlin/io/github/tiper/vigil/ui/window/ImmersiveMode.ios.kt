package io.github.tiper.vigil.ui.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect

/** Only SwiftUI, which holds all of this, can hide the status bar, so it's told when to. */
object StatusBar {
    private var hiding = 0
    private var listener: (Boolean) -> Unit = {}

    /** Calls [listener] with whether the status bar should be hidden, now and whenever that changes. */
    fun observe(listener: (Boolean) -> Unit) {
        this.listener = listener
        listener(hiding > 0)
    }

    internal fun hide(by: Int) {
        hiding += by
        listener(hiding > 0)
    }
}

@Composable
actual fun ImmersiveMode() {
    DisposableEffect(Unit) {
        StatusBar.hide(1)
        onDispose { StatusBar.hide(-1) }
    }
}
