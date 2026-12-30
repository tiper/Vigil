package io.github.tiper.vigil.feature.viewer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.ui.input.isOk
import kotlin.math.abs
import kotlin.math.sign
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** The picture following a finger across to the next camera, or back if it doesn't go far enough. */
internal class CameraSwipe(private val scope: CoroutineScope) {
    private val offset = Animatable(0f)

    /** How far aside the picture is, in pixels. */
    val pictureOffset: Float get() = offset.value

    fun drag(amount: Float) {
        scope.launch { offset.snapTo(offset.value + amount) }
    }

    /** Sends the picture off the side it's headed, then calls [onGone]; or brings it back within [threshold]. */
    fun release(threshold: Float, width: Float, onGone: (towards: Int) -> Unit) {
        scope.launch {
            val direction = if (abs(offset.value) < threshold) 0 else offset.value.sign.toInt()
            if (direction == 0) {
                offset.animateTo(0f, spring(stiffness = Spring.StiffnessMediumLow))
            } else {
                offset.animateTo(direction * width, tween(SWIPE_OUT_MILLIS))
                onGone(direction)
            }
        }
    }
}

/** Swiping across the picture goes to the next camera (leftwards) or the previous one. */
internal fun Modifier.switchCameraOnSwipe(
    swipe: CameraSwipe,
    neighbours: CameraViewerViewModel.Neighbours?,
    onSwitchCamera: (CameraId) -> Unit,
): Modifier = pointerInput(neighbours) {
    // Stays in the chain even with nothing to do: leaving it shifts the gestures after it onto each other's nodes.
    if (neighbours == null) return@pointerInput
    detectHorizontalDragGestures(
        onDragEnd = {
            swipe.release(SWIPE_THRESHOLD.toPx(), size.width.toFloat()) { towards ->
                onSwitchCamera(if (towards < 0) neighbours.next else neighbours.previous)
            }
        },
        onDragCancel = { swipe.release(Float.MAX_VALUE, size.width.toFloat()) {} },
    ) { _, amount -> swipe.drag(amount) }
}

private val SWIPE_THRESHOLD = 64.dp
private const val SWIPE_OUT_MILLIS = 160

internal val KeyEvent.isZoomIn: Boolean
    get() = key == Key.Plus || key == Key.NumPadAdd || key == Key.Equals || key == Key.ChannelUp || key == Key.ZoomIn

internal val KeyEvent.isZoomOut: Boolean
    get() = key == Key.Minus || key == Key.NumPadSubtract || key == Key.ChannelDown || key == Key.ZoomOut

/**
 * D-pad / arrow keys pan and tilt, +/- and channel keys zoom, for as long as the key is held.
 * Key repeats are ignored so a held key sends a single move.
 *
 * @param zooms whether the camera does; the zoom keys are left alone where it doesn't.
 */
@Composable
internal fun Modifier.ptzKeys(zooms: Boolean, onMove: (PtzVelocity) -> Unit, onStop: () -> Unit): Modifier {
    val move by rememberUpdatedState(onMove)
    val stop by rememberUpdatedState(onStop)
    val held = remember { HeldMove({ move(it) }, { stop() }) }
    // The viewer can close, or a tour move on, while a key is down.
    DisposableEffect(held) { onDispose(held::release) }
    OnWindowUnfocused(held::release)
    return onKeyEvent { event ->
        val velocity = when {
            event.key == Key.DirectionUp -> PtzVelocity(tilt = PTZ_SPEED)
            event.key == Key.DirectionDown -> PtzVelocity(tilt = -PTZ_SPEED)
            event.key == Key.DirectionLeft -> PtzVelocity(pan = -PTZ_SPEED)
            event.key == Key.DirectionRight -> PtzVelocity(pan = PTZ_SPEED)
            !zooms -> null
            event.isZoomIn -> PtzVelocity(zoom = PTZ_SPEED)
            event.isZoomOut -> PtzVelocity(zoom = -PTZ_SPEED)
            else -> null
        }
        held.onKey(event.key, event.type, velocity)
    }
}

/** Moves the camera for as long as a key is held, one key at a time. */
internal class HeldMove(private val onMove: (PtzVelocity) -> Unit, private val onStop: () -> Unit) {
    private var held: Key? = null

    /**
     * @param velocity what [key] does now, or `null` if nothing.
     * @return whether the key was used.
     */
    fun onKey(key: Key, type: KeyEventType, velocity: PtzVelocity?): Boolean {
        // First, whatever the key does by now: the camera is still moving.
        if (type == KeyEventType.KeyUp && key == held) {
            release()
            return true
        }
        if (velocity == null) return false
        if (type == KeyEventType.KeyDown && held == null) {
            held = key
            onMove(velocity)
        }
        return true
    }

    /** Stops what a key still held began: for when the keys go, and that key's release with them. */
    fun release() {
        if (held == null) return
        held = null
        onStop()
    }
}

/**
 * Calls [onUnfocused] when the window goes to the back, as with Cmd-Tab. A key held then is let go in
 * another app, and on desktop the focus inside the window stays where it was, so nothing else says so.
 */
@Composable
internal fun OnWindowUnfocused(onUnfocused: () -> Unit) {
    val focused = LocalWindowInfo.current.isWindowFocused
    val unfocused by rememberUpdatedState(onUnfocused)
    LaunchedEffect(focused) { if (!focused) unfocused() }
}

/** +/−, Channel ± and the zoom keys zoom about the centre by the factor they pass. */
internal fun Modifier.digitalZoomKeys(onZoom: (Float) -> Unit): Modifier = onKeyEvent { event ->
    if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
    when {
        event.isZoomIn -> onZoom(ZOOM_STEP)
        event.isZoomOut -> onZoom(1 / ZOOM_STEP)
        else -> return@onKeyEvent false
    }
    true
}

private const val ZOOM_STEP = 1.5f

/** 1 to 9 turn the camera to its first nine saved positions. */
internal fun Modifier.presetKeys(presets: List<PtzPreset>, onPreset: (PtzPreset) -> Unit): Modifier =
    if (presets.isEmpty()) this else onKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
        val index = DIGIT_KEYS.indexOf(event.key).takeIf { it >= 0 } ?: NUMPAD_KEYS.indexOf(event.key)
        val preset = presets.getOrNull(index) ?: return@onKeyEvent false
        onPreset(preset)
        true
    }

/** How many saved positions have a key of their own. */
internal const val PRESET_KEYS = 9

private val DIGIT_KEYS = listOf(Key.One, Key.Two, Key.Three, Key.Four, Key.Five, Key.Six, Key.Seven, Key.Eight, Key.Nine)
private val NUMPAD_KEYS = listOf(
    Key.NumPad1, Key.NumPad2, Key.NumPad3, Key.NumPad4, Key.NumPad5, Key.NumPad6, Key.NumPad7, Key.NumPad8, Key.NumPad9,
)

/** Left and right go to the previous and next camera. */
internal fun Modifier.switchCameraKeys(neighbours: CameraViewerViewModel.Neighbours?, onSwitchCamera: (CameraId) -> Unit): Modifier =
    if (neighbours == null) this else onKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
        when (event.key) {
            Key.DirectionLeft -> onSwitchCamera(neighbours.previous)
            Key.DirectionRight -> onSwitchCamera(neighbours.next)
            else -> return@onKeyEvent false
        }
        true
    }

/** OK or Enter, on the picture: the way onto the controls. */
internal fun Modifier.okKey(onPress: () -> Unit): Modifier = onKeyEvent { event ->
    if (!event.isOk) return@onKeyEvent false
    if (event.type == KeyEventType.KeyDown) onPress()
    true
}

/** On the controls, Back returns to the picture rather than leaving the camera. */
internal fun Modifier.backToPicture(onBack: () -> Unit): Modifier = onPreviewKeyEvent { event ->
    if (event.key != Key.Back && event.key != Key.Escape) return@onPreviewKeyEvent false
    if (event.type == KeyEventType.KeyUp) onBack()
    true
}

/**
 * What the keys do on the viewer. On the picture they turn a camera that can be turned, through
 * [ptz], and go to its [presets], the picture zooming where the lens doesn't; one that can't has its picture zoomed, and left and right change
 * camera. OK brings the controls up. From a control, back returns to the picture.
 *
 * @param onPicture whether the picture has the focus, rather than a control.
 * @param ptz `null` for a camera that can't be turned.
 */
@Composable
internal fun Modifier.viewerKeys(
    onPicture: Boolean,
    ptz: ViewerPtz?,
    presets: List<PtzPreset>,
    neighbours: CameraViewerViewModel.Neighbours?,
    onBackToPicture: () -> Unit,
    onZoom: (Float) -> Unit,
    onSwitchCamera: (CameraId) -> Unit,
    onControls: () -> Unit,
): Modifier = when {
    !onPicture -> backToPicture(onBackToPicture)
    ptz != null -> {
        val zooms by ptz.canZoom.collectAsStateWithLifecycle()
        val keys = ptzKeys(zooms, ptz::move, ptz::stopMoving)
        (if (zooms) keys else keys.digitalZoomKeys(onZoom)).presetKeys(presets, ptz::goToPreset).okKey(onControls)
    }
    else -> digitalZoomKeys(onZoom).switchCameraKeys(neighbours, onSwitchCamera).okKey(onControls)
}
