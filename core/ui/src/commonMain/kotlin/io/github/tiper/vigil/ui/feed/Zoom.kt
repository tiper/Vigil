package io.github.tiper.vigil.ui.feed

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.unit.IntSize
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Digital zoom on a camera's picture: [scale] times larger about the view's centre, then moved by
 * [offset] pixels. It never leaves the view uncovered.
 */
@Immutable
data class Zoom(val scale: Float = 1f, val offset: Offset = Offset.Zero) {
    val isZoomed: Boolean get() = scale > 1.01f

    /** Zoomed by [factor] about [focus] (a point in the view, from its top-left), then moved by [pan]. */
    fun transformed(factor: Float, focus: Offset, pan: Offset, size: IntSize): Zoom {
        val newScale = (scale * factor).coerceIn(1f, MAX_SCALE)
        if (newScale == 1f) return None
        val k = newScale / scale
        val centre = Offset(size.width / 2f, size.height / 2f)
        // The picture's point under the focus stays under it.
        val fromCentre = focus - centre
        val moved = fromCentre - (fromCentre - offset) * k + pan
        return Zoom(newScale, clamp(moved, newScale, size))
    }

    /** The same spot as closely, in a view that went from one size to another: a picture as wide as [aspect] says is fitted in both. */
    fun resized(from: IntSize, to: IntSize, aspect: Float): Zoom {
        if (!isZoomed || from == to) return this
        val before = from.fitted(aspect)
        if (before == 0f) return None
        return copy(offset = clamp(offset * (to.fitted(aspect) / before), scale, to))
    }

    companion object {
        val None = Zoom()
        const val MAX_SCALE = 8f
        const val DOUBLE_TAP_SCALE = 2.5f

        /** How wide the picture is in a view this size. */
        private fun IntSize.fitted(aspect: Float): Float = min(width.toFloat(), height * aspect)

        private fun clamp(offset: Offset, scale: Float, size: IntSize): Offset {
            val maxX = (scale - 1) * size.width / 2
            val maxY = (scale - 1) * size.height / 2
            return Offset(offset.x.coerceIn(-maxX, maxX), offset.y.coerceIn(-maxY, maxY))
        }
    }
}

/** For what never zooms: drawn without a graphics layer. */
internal val NoZoom: () -> Zoom = { Zoom.None }

/** Draws the content zoomed; the caller clips it to its bounds. */
internal fun Modifier.zoomed(zoom: Zoom): Modifier =
    if (zoom == Zoom.None) this else graphicsLayer {
        scaleX = zoom.scale
        scaleY = zoom.scale
        translationX = zoom.offset.x
        translationY = zoom.offset.y
    }

/**
 * Draws the content zoomed, reading [zoom] only as it draws: a pinch then redraws the picture
 * without recomposing anything. The caller clips it to its bounds.
 */
internal fun Modifier.zoomed(zoom: () -> Zoom): Modifier =
    if (zoom === NoZoom) this else graphicsLayer {
        val current = zoom()
        scaleX = current.scale
        scaleY = current.scale
        translationX = current.offset.x
        translationY = current.offset.y
    }

/** A press held still on the picture, and what comes of it. Offsets and sizes are in pixels of its box. */
interface PictureHold {
    fun onStart(at: Offset, size: IntSize)

    /** The finger moved by [by] on the way. */
    fun onDrag(by: Offset, size: IntSize)

    /** @param still where the press was, if it let go there without dragging. */
    fun onEnd(still: Offset?, size: IntSize)
}

/**
 * Pinch to zoom, drag to move about while zoomed, double-tap to zoom in on a spot or back out,
 * a single tap to [onTap], a press held still to [hold], and the mouse wheel or trackpad to zoom about the pointer. A one-finger drag at normal size is
 * left to whatever is underneath (such as swiping to the next camera).
 */
@Composable
fun Modifier.zoomGestures(zoom: Zoom, onTap: (() -> Unit)? = null, hold: PictureHold? = null, onZoom: (Zoom) -> Unit): Modifier =
    zoomGestures({ zoom }, onTap, hold, onZoom)

/** [zoomGestures], reading [zoom] only as a gesture needs it, so that what holds it needn't recompose for each change. */
@Composable
fun Modifier.zoomGestures(zoom: () -> Zoom, onTap: (() -> Unit)? = null, hold: PictureHold? = null, onZoom: (Zoom) -> Unit): Modifier {
    val zoomNow by rememberUpdatedState(zoom)
    val update by rememberUpdatedState(onZoom)
    val tap by rememberUpdatedState(onTap)
    val press by rememberUpdatedState(hold)
    var held by remember { mutableStateOf<Offset?>(null) }
    var dragged by remember { mutableStateOf(false) }
    return this
        .pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                // A finger is never quite still: until it has really moved, this may still be a tap.
                var moving = false
                do {
                    val event = awaitPointerEvent()
                    val fingers = event.changes.count { it.pressed }
                    val at = held
                    if (at != null && fingers == 1) {
                        val pan = event.calculatePan()
                        if (pan != Offset.Zero) {
                            dragged = dragged || (event.changes.first { it.pressed }.position - at).getDistance() > viewConfiguration.touchSlop
                            if (dragged) press?.onDrag(pan, size)
                        }
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    } else if (fingers >= 2 || (fingers == 1 && zoomNow().isZoomed)) {
                        moving = moving || fingers >= 2 || (event.changes.first { it.pressed }.position - down.position).getDistance() > viewConfiguration.touchSlop
                        if (moving) {
                            val current = zoomNow()
                            val next = current.transformed(event.calculateZoom(), event.calculateCentroid(useCurrent = true), event.calculatePan(), size)
                            if (next != current) update(next)
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    }
                } while (event.changes.any { it.pressed })
                held?.let { at -> press?.onEnd(at.takeUnless { dragged }, size) }
                held = null
                dragged = false
            }
        }
        .pointerInput(Unit) {
            detectTapGestures(
                onTap = { tap?.invoke() },
                onLongPress = { at ->
                    press?.takeIf { !zoomNow().isZoomed }?.let {
                        held = at
                        it.onStart(at, size)
                    }
                },
                onDoubleTap = { at ->
                    update(if (zoomNow().isZoomed) Zoom.None else Zoom.None.transformed(Zoom.DOUBLE_TAP_SCALE, at, Offset.Zero, size))
                },
            )
        }
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent()
                    if (event.type != PointerEventType.Scroll) continue
                    val change = event.changes.firstOrNull() ?: continue
                    val delta = change.scrollDelta.y
                    if (delta == 0f) continue
                    val factor = exp(-delta * WHEEL_STEP)
                    update(zoomNow().transformed(max(0.5f, min(2f, factor)), change.position, Offset.Zero, size))
                    change.consume()
                }
            }
        }
}

private const val WHEEL_STEP = 0.15f
