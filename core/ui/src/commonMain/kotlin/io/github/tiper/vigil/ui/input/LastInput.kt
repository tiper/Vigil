package io.github.tiper.vigil.ui.input

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.LocalRippleThemeConfiguration
import androidx.compose.material3.RippleDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput

/** The kind of input used last: keys (D-pad, remote, keyboard), a mouse, or a finger. */
enum class LastInput { Keys, Mouse, Touch }

private val LocalLastInput = staticCompositionLocalOf<State<LastInput>> { mutableStateOf(LastInput.Touch) }

/** What was used last, read while composing. */
val lastInput: LastInput
    @Composable get() = LocalLastInput.current.value

/**
 * Tracks the last kind of input, like CSS `:focus-visible`: a key that moves around goes to [LastInput.Keys]
 * and a pointer press or scroll leaves it. Starts from what the device is made for, so that nothing
 * for keys alone shows on a phone before it's first touched.
 */
@Composable
fun LastInputHost(content: @Composable () -> Unit) {
    val initial = if (startsOnKeys()) LastInput.Keys else LastInput.Touch
    val input = remember { mutableStateOf(initial) }
    Box(
        Modifier
            .onPreviewKeyEvent {
                if (it.key.movesFocus) input.value = LastInput.Keys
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
        CompositionLocalProvider(
            LocalLastInput provides input,
            // Only for keys: on a computer a click leaves focus behind too.
            LocalRippleThemeConfiguration provides
                if (input.value == LastInput.Keys) RippleDefaults.InsetFocusRingThemeConfiguration else RippleDefaults.OpacityFocusThemeConfiguration,
            content = content,
        )
    }
}

/**
 * Whether pressing it means someone is finding their way with keys. A phone sends the others too:
 * Back, its volume buttons, and what its keyboard on the screen deletes.
 */
internal val Key.movesFocus: Boolean
    get() = this == Key.DirectionUp || this == Key.DirectionDown || this == Key.DirectionLeft || this == Key.DirectionRight ||
        this == Key.DirectionCenter || this == Key.Tab || this == Key.PageUp || this == Key.PageDown ||
        this == Key.ChannelUp || this == Key.ChannelDown || this == Key.MoveHome || this == Key.MoveEnd || this == Key.Menu

/** Whether keys are the likeliest way in before anything has been pressed. */
@Composable
internal expect fun startsOnKeys(): Boolean
