package io.github.tiper.vigil.ui.chrome

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalAccessibilityManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Whether the controls over a picture are showing: they hide when left alone, unless something holds them up. */
@Stable
class ChromeState {
    var visible by mutableStateOf(true)
        private set

    /** Held up by the screen: a problem with the picture, or a remote on the controls. */
    var pinned by mutableStateOf(false)
    var touching by mutableStateOf(false)
    var activity by mutableIntStateOf(0)

    /** Counted, as a menu can open over a question, and something said can outlast the button it was started with. */
    private var holds by mutableIntStateOf(0)

    val held: Boolean get() = pinned || touching || holds > 0

    /** Holds the controls up until [release]. */
    fun hold() {
        holds++
    }

    fun release() {
        holds--
    }

    fun show() {
        visible = true
        activity++
    }

    fun toggle() {
        visible = !visible
        activity++
    }

    fun hide() {
        visible = false
    }
}

@Composable
fun rememberChromeState(shown: Boolean = true): ChromeState {
    val state = remember { ChromeState().apply { if (!shown) hide() } }
    // Longer, or for good, for people using accessibility services that ask for it.
    val timeout = LocalAccessibilityManager.current
        ?.calculateRecommendedTimeoutMillis(HIDE_AFTER_MS, containsIcons = true, containsControls = true)
        ?: HIDE_AFTER_MS
    // Not keys of the effect: a moving finger counts as activity dozens of times a second.
    LaunchedEffect(state, timeout) {
        snapshotFlow { Triple(state.visible, state.held, state.activity) }.collectLatest { (visible, held) ->
            if (visible && !held) {
                delay(timeout)
                // Hidden, they can't be found by those who find them by ear.
                if (!needsControlsInSight()) state.hide()
            }
        }
    }
    return state
}

/** Holds the controls up while [condition] is so and this is on screen: a menu is open, or a question over the picture. */
@Composable
fun ChromeState.HoldWhile(condition: Boolean) {
    if (!condition) return
    DisposableEffect(this) {
        hold()
        onDispose { release() }
    }
}

/** Whether the device is being used through something that only reaches what's on screen, where [LocalAccessibilityManager] doesn't tell. */
internal expect fun needsControlsInSight(): Boolean

private const val HIDE_AFTER_MS = 4_000L

/**
 * Any touch or key counts as use, whatever it lands on; a mouse moving also brings the controls back.
 *
 * @param touchShows whether a touch does too, where a tap on the picture has another job.
 */
fun Modifier.chromeActivity(chrome: ChromeState, touchShows: Boolean = false): Modifier = this
    .pointerInput(chrome) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                chrome.touching = event.changes.any { it.pressed }
                val mouse = event.changes.any { it.type == PointerType.Mouse }
                if ((mouse && event.type == PointerEventType.Move) || (touchShows && chrome.touching)) chrome.show() else chrome.activity++
            }
        }
    }
    .onPreviewKeyEvent {
        chrome.activity++
        false
    }

@Composable
fun ChromeFade(visible: Boolean, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    AnimatedVisibility(visible, modifier, enter = fadeIn(tween(200)), exit = fadeOut(tween(300))) { content() }
}
