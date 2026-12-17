package io.github.tiper.vigil.feature.viewer

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowLeft
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.feature.viewer.resources.Res
import io.github.tiper.vigil.feature.viewer.resources.ptz_failed
import io.github.tiper.vigil.feature.viewer.resources.ptz_pan_left
import io.github.tiper.vigil.feature.viewer.resources.ptz_pan_right
import io.github.tiper.vigil.feature.viewer.resources.ptz_stick
import io.github.tiper.vigil.feature.viewer.resources.ptz_tilt_down
import io.github.tiper.vigil.feature.viewer.resources.ptz_tilt_up
import io.github.tiper.vigil.feature.viewer.resources.ptz_zoom_in
import io.github.tiper.vigil.feature.viewer.resources.ptz_zoom_out
import io.github.tiper.vigil.ui.focus.focusHighlight
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.input.isOk
import io.github.tiper.vigil.ui.theme.VigilColors
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal const val PTZ_SPEED = 0.5f

/**
 * Zoom buttons to press and hold; letting go stops the camera. Pan and tilt are by the picture
 * itself, which assistive technology can't drag, so it gets them as actions here.
 *
 * @param pad show buttons for pan and tilt as well. Dragging the picture is a finger's way of
 *  aiming and the arrow keys are a keyboard's, but a mouse has neither: holding still on the
 *  picture to take hold of it is nobody's first guess, so a pointer gets something to press.
 */
@Composable
internal fun PtzControls(ptz: ViewerPtz, pad: Boolean, modifier: Modifier = Modifier) {
    val canZoom by ptz.canZoom.collectAsStateWithLifecycle()
    Box(modifier) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.turnActions(ptz)) {
            if (pad) Cross(ptz, OverPicture, gap = 8.dp)
            if (canZoom) {
                ZoomButtons(ptz, OverPicture, Modifier.padding(top = if (pad) 16.dp else 0.dp))
            } else if (!pad) {
                // Nothing to see, but assistive technology still needs something to find its actions on.
                Spacer(Modifier.size(48.dp))
            }
        }
        MoveFailure(ptz, Modifier.align(Alignment.TopEnd).above())
    }
}

/** The same below the picture, where there's room for the zoom buttons beside the rest. */
@Composable
internal fun PtzPad(ptz: ViewerPtz, modifier: Modifier = Modifier) {
    val colors = HoldColors(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.onSurface)
    val canZoom by ptz.canZoom.collectAsStateWithLifecycle()
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(40.dp),
        modifier = modifier.turnActions(ptz),
    ) {
        // Apart enough to keep the cross a cross, with nothing in the middle to press.
        Cross(ptz, colors, gap = 48.dp)
        if (canZoom) ZoomButtons(ptz, colors)
    }
}

@Composable
private fun ZoomButtons(ptz: ViewerPtz, colors: HoldColors, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HoldButton(Icons.Default.Add, Res.string.ptz_zoom_in, PtzVelocity(zoom = PTZ_SPEED), ptz, colors)
        HoldButton(VigilIcons.Remove, Res.string.ptz_zoom_out, PtzVelocity(zoom = -PTZ_SPEED), ptz, colors)
    }
}

/** @param gap between left and right. */
@Composable
private fun Cross(ptz: ViewerPtz, colors: HoldColors, gap: Dp) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HoldButton(Icons.Default.KeyboardArrowUp, Res.string.ptz_tilt_up, PtzVelocity(tilt = PTZ_SPEED), ptz, colors)
        Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
            HoldButton(Icons.Default.KeyboardArrowLeft, Res.string.ptz_pan_left, PtzVelocity(pan = -PTZ_SPEED), ptz, colors)
            HoldButton(Icons.Default.KeyboardArrowRight, Res.string.ptz_pan_right, PtzVelocity(pan = PTZ_SPEED), ptz, colors)
        }
        HoldButton(Icons.Default.KeyboardArrowDown, Res.string.ptz_tilt_down, PtzVelocity(tilt = -PTZ_SPEED), ptz, colors)
    }
}

/** Turning the camera, for assistive technology. */
@Composable
private fun Modifier.turnActions(ptz: ViewerPtz): Modifier {
    val scope = rememberCoroutineScope()
    val actions = listOf(
        stringResource(Res.string.ptz_pan_left) to PtzVelocity(pan = -PTZ_SPEED),
        stringResource(Res.string.ptz_pan_right) to PtzVelocity(pan = PTZ_SPEED),
        stringResource(Res.string.ptz_tilt_up) to PtzVelocity(tilt = PTZ_SPEED),
        stringResource(Res.string.ptz_tilt_down) to PtzVelocity(tilt = -PTZ_SPEED),
    ).map { (label, velocity) -> CustomAccessibilityAction(label) { scope.nudge(velocity, ptz::move, ptz::stopMoving) } }
    val label = stringResource(Res.string.ptz_stick)
    return semantics {
        contentDescription = label
        customActions = actions
    }
}

/** Says the camera didn't take the last move. */
@Composable
internal fun MoveFailure(ptz: ViewerPtz, modifier: Modifier) {
    val failed by ptz.ptzFailed.collectAsStateWithLifecycle()
    if (!failed) return
    Text(
        stringResource(Res.string.ptz_failed),
        color = Color.White,
        style = MaterialTheme.typography.labelMedium,
        modifier = modifier
            .background(VigilColors.Record, CircleShape)
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Immutable
private data class HoldColors(val container: Color, val content: Color)

private val OverPicture = HoldColors(VigilColors.Control, Color.White)

/** Sits just above the top end of its parent and takes up no room, so a finger's target stays put. */
private fun Modifier.above() = layout { measurable, _ ->
    val placeable = measurable.measure(Constraints(maxWidth = FAILURE_WIDTH.roundToPx()))
    layout(0, 0) { placeable.placeRelative(-placeable.width, -placeable.height - FAILURE_GAP.roundToPx()) }
}

/** A short move for assistive technology, where nothing can be held down. */
internal fun CoroutineScope.nudge(velocity: PtzVelocity, onMove: (PtzVelocity) -> Unit, onStop: () -> Unit): Boolean {
    launch {
        onMove(velocity)
        try {
            delay(NUDGE)
        } finally {
            // What was pressed can go before the camera has stopped.
            onStop()
        }
    }
    return true
}

private val NUDGE = 300.milliseconds

private val FAILURE_WIDTH = 260.dp
private val FAILURE_GAP = 4.dp

@Composable
private fun HoldButton(
    icon: ImageVector,
    label: StringResource,
    velocity: PtzVelocity,
    ptz: ViewerPtz,
    colors: HoldColors,
) {
    val move by rememberUpdatedState(ptz::move)
    val stop by rememberUpdatedState(ptz::stopMoving)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    var pressed by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (pressed) 0.9f else 1f)
    val description = stringResource(label)
    // The button can go while a key holds it, and that key's release with it.
    DisposableEffect(Unit) { onDispose { if (pressed) stop() } }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(48.dp)
            .scale(scale)
            .clip(CircleShape)
            .background(colors.container)
            .semantics {
                role = Role.Button
                contentDescription = description
                onClick { scope.nudge(velocity, move, stop) }
            }
            .onKeyEvent { event ->
                if (!event.isOk && event.key != Key.Spacebar) return@onKeyEvent false
                when (event.type) {
                    KeyEventType.KeyDown -> if (!pressed) {
                        pressed = true
                        move(velocity)
                    }
                    KeyEventType.KeyUp -> if (pressed) {
                        pressed = false
                        stop()
                    }
                }
                true
            }
            // Focus can go while a key is held, and that key's release with it.
            .onFocusChanged {
                if (!it.isFocused && pressed) {
                    pressed = false
                    stop()
                }
            }
            .focusHighlight(CircleShape)
            .focusable()
            .pointerInput(velocity) {
                awaitEachGesture {
                    awaitFirstDown().consume()
                    pressed = true
                    haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                    move(velocity)
                    try {
                        // A finger drifts while it holds: that's neither letting go nor scrolling the page.
                        do {
                            val event = awaitPointerEvent()
                            event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                    } finally {
                        pressed = false
                        stop()
                    }
                }
            },
    ) {
        Icon(icon, contentDescription = null, tint = colors.content)
    }
}
