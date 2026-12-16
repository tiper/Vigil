package io.github.tiper.vigil.ui.focus

import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.WindowInfo
import kotlinx.coroutines.flow.first

/** Takes focus in a [window] that's still opening, like a dialog's: asked any sooner, it isn't there yet to take it. */
suspend fun FocusRequester.requestOnceShown(window: WindowInfo) {
    snapshotFlow { window.isWindowFocused }.first { it }
    runCatching { requestFocus() }
}
