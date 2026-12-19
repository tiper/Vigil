package io.github.tiper.vigil.feature.cameras.list

import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import io.github.tiper.vigil.ui.input.isOk

/** A keyboard's menu key, and a mouse's other button. */
internal fun Modifier.opensMenu(onOpen: () -> Unit): Modifier = onKeyEvent { event ->
    (event.key == Key.Menu).also { if (it && event.type == KeyEventType.KeyUp) onOpen() }
}.onSecondaryClick(onOpen)

/**
 * [selectable] as a tab, where holding OK does [onHeld] instead, for a remote without a menu key. It
 * does so as the key comes up: a menu would otherwise take the rest of the press for its own.
 */
internal fun Modifier.selectableTab(selected: Boolean, onHeld: () -> Unit, onClick: () -> Unit): Modifier = composed {
    var presses by remember { mutableIntStateOf(0) }
    onFocusChanged { presses = 0 }
        .onPreviewKeyEvent { event ->
            // A key that's held goes on being pressed.
            if (event.isOk && event.type == KeyEventType.KeyDown) presses++
            false
        }
        .selectable(selected, role = Role.Tab) {
            val held = presses > 1
            presses = 0
            if (held) onHeld() else onClick()
        }
}

/** A mouse's other button. */
private fun Modifier.onSecondaryClick(onClick: () -> Unit): Modifier = composed {
    val click by rememberUpdatedState(onClick)
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                    event.changes.forEach { it.consume() }
                    click()
                }
            }
        }
    }
}
