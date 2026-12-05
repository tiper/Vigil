package io.github.tiper.vigil.ui.input

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalInputModeManager

/** The kind of input used last: keys (D-pad, remote, keyboard), a mouse, or a finger. */
enum class LastInput { Keys, Mouse, Touch }

private val LocalLastInput = staticCompositionLocalOf<State<LastInput>> { mutableStateOf(LastInput.Touch) }

/** What was used last, read while composing. */
val lastInput: LastInput
    @Composable get() = LocalLastInput.current.value

/**
 * Tracks the last kind of input, like CSS `:focus-visible`: a key press goes to [LastInput.Keys]
 * and a pointer press or scroll leaves it. Starts from the platform's own input mode, which is
 * "keyboard" on Android TV.
 */
@Composable
fun LastInputHost(content: @Composable () -> Unit) {
    val initial = if (LocalInputModeManager.current.inputMode == InputMode.Keyboard) LastInput.Keys else LastInput.Touch
    val input = remember { mutableStateOf(initial) }
    Box(
        Modifier
            .onPreviewKeyEvent {
                input.value = LastInput.Keys
                false
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val mouse = event.changes.any { it.type == PointerType.Mouse }
                        when {
                            event.type == PointerEventType.Press || event.type == PointerEventType.Scroll ->
                                input.value = if (mouse) LastInput.Mouse else LastInput.Touch
                            // Never from keys: Compose also sends synthetic moves when content
                            // slides under a resting mouse, e.g. while a pager animates.
                            mouse && input.value == LastInput.Touch -> input.value = LastInput.Mouse
                        }
                    }
                }
            },
    ) {
        CompositionLocalProvider(LocalLastInput provides input, content = content)
    }
}
