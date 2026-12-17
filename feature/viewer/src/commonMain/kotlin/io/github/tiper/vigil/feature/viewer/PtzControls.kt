package io.github.tiper.vigil.feature.viewer

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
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
import io.github.tiper.vigil.ui.theme.VigilColors
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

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
    val failed by ptz.ptzFailed.collectAsStateWithLifecycle()
    val canZoom by ptz.canZoom.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val actions = listOf(
        stringResource(Res.string.ptz_pan_left) to PtzVelocity(pan = -PTZ_SPEED),
        stringResource(Res.string.ptz_pan_right) to PtzVelocity(pan = PTZ_SPEED),
        stringResource(Res.string.ptz_tilt_up) to PtzVelocity(tilt = PTZ_SPEED),
        stringResource(Res.string.ptz_tilt_down) to PtzVelocity(tilt = -PTZ_SPEED),
    ).map { (label, velocity) -> CustomAccessibilityAction(label) { scope.nudge(velocity, ptz::move, ptz::stopMoving) } }
    val label = stringResource(Res.string.ptz_stick)
    Box(modifier) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.semantics {
                contentDescription = label
                customActions = actions
            },
        ) {
            if (pad) {
                HoldButton(Icons.Default.KeyboardArrowUp, Res.string.ptz_tilt_up, PtzVelocity(tilt = PTZ_SPEED), ptz::move, ptz::stopMoving)
                Spacer(Modifier.size(8.dp))
                Row {
                    HoldButton(Icons.Default.KeyboardArrowLeft, Res.string.ptz_pan_left, PtzVelocity(pan = -PTZ_SPEED), ptz::move, ptz::stopMoving)
                    // Keeps the cross a cross, with nothing in the middle to press.
                    Spacer(Modifier.size(8.dp))
                    HoldButton(Icons.Default.KeyboardArrowRight, Res.string.ptz_pan_right, PtzVelocity(pan = PTZ_SPEED), ptz::move, ptz::stopMoving)
                }
                Spacer(Modifier.size(8.dp))
                HoldButton(Icons.Default.KeyboardArrowDown, Res.string.ptz_tilt_down, PtzVelocity(tilt = -PTZ_SPEED), ptz::move, ptz::stopMoving)
                Spacer(Modifier.size(16.dp))
            }
            if (canZoom) {
                HoldButton(Icons.Default.Add, Res.string.ptz_zoom_in, PtzVelocity(zoom = PTZ_SPEED), ptz::move, ptz::stopMoving)
                Spacer(Modifier.size(8.dp))
                HoldButton(VigilIcons.Remove, Res.string.ptz_zoom_out, PtzVelocity(zoom = -PTZ_SPEED), ptz::move, ptz::stopMoving)
            } else if (!pad) {
                // Nothing to see, but assistive technology still needs something to find its actions on.
                Spacer(Modifier.size(48.dp))
            }
        }
        if (failed) {
            Text(
                stringResource(Res.string.ptz_failed),
                color = Color.White,
                style = MaterialTheme.typography.labelMedium,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .above()
                    .background(VigilColors.Record, CircleShape)
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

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
    onMove: (PtzVelocity) -> Unit,
    onStop: () -> Unit,
) {
    val move by rememberUpdatedState(onMove)
    val stop by rememberUpdatedState(onStop)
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
            .background(VigilColors.Scrim)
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
                detectTapGestures(
                    onPress = {
                        pressed = true
                        haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                        move(velocity)
                        try {
                            tryAwaitRelease()
                        } finally {
                            pressed = false
                            stop()
                        }
                    },
                )
            },
    ) {
        Icon(icon, contentDescription = null, tint = Color.White)
    }
}
