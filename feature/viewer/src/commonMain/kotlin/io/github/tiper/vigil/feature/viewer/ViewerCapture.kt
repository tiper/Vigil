package io.github.tiper.vigil.feature.viewer

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.feature.viewer.resources.Res
import io.github.tiper.vigil.feature.viewer.resources.control_lens
import io.github.tiper.vigil.feature.viewer.resources.control_light
import io.github.tiper.vigil.feature.viewer.resources.control_photo
import io.github.tiper.vigil.feature.viewer.resources.control_record
import io.github.tiper.vigil.feature.viewer.resources.control_stop
import io.github.tiper.vigil.feature.viewer.resources.lens_back
import io.github.tiper.vigil.feature.viewer.resources.lens_front
import io.github.tiper.vigil.feature.viewer.resources.light_brighter
import io.github.tiper.vigil.feature.viewer.resources.light_off
import io.github.tiper.vigil.feature.viewer.resources.light_on
import io.github.tiper.vigil.feature.viewer.resources.recording_indicator
import io.github.tiper.vigil.feature.viewer.resources.start_recording
import io.github.tiper.vigil.feature.viewer.resources.stop_recording
import io.github.tiper.vigil.feature.viewer.resources.take_snapshot
import io.github.tiper.vigil.ui.feed.PictureGrabber
import io.github.tiper.vigil.ui.focus.focusHighlight
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.theme.VigilColors
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/**
 * Snapshot, record, talk, lens and light, in the corner a thumb reaches, along the longer side of the
 * screen. The ones most cameras have are nearest the corner, so going from one camera to another
 * leaves each button where it was, or as near as can be.
 */
@Composable
internal fun CaptureActions(
    viewModel: CameraViewerViewModel,
    grabber: PictureGrabber,
    talking: Talking?,
    stacked: Boolean,
    onSnapshot: () -> Unit,
    modifier: Modifier = Modifier,
) {
    CaptureLayout(stacked, modifier) { CameraActions(viewModel, grabber, talking, named = false, onSnapshot) }
}

/**
 * What there is to do with the camera on screen, for whoever calls this to lay out.
 *
 * @param named below the picture, each with its name under it, rather than over it. Those that most
 *  cameras have are then there from the start, waiting for the picture, so that none moves.
 */
@Composable
internal fun CameraActions(
    viewModel: CameraViewerViewModel,
    grabber: PictureGrabber,
    talking: Talking?,
    named: Boolean,
    onSnapshot: () -> Unit,
) {
    val canCapture by viewModel.canCapture.collectAsStateWithLifecycle()
    val recording by viewModel.recording.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    val recordingNow = recording != null
    if (named || canCapture || recordingNow) {
        CaptureButton(
            VigilIcons.PhotoCamera,
            stringResource(Res.string.take_snapshot),
            name = stringResource(Res.string.control_photo).takeIf { named },
            enabled = canCapture,
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                onSnapshot()
                viewModel.takeSnapshot(grabber)
            },
        )
        if (viewModel.canRecord) {
            CaptureButton(
                if (recordingNow) VigilIcons.Stop else VigilIcons.Record,
                stringResource(if (recordingNow) Res.string.stop_recording else Res.string.start_recording),
                name = stringResource(if (recordingNow) Res.string.control_stop else Res.string.control_record).takeIf { named },
                tint = VigilColors.Record.takeUnless { recordingNow && !named },
                enabled = canCapture || recordingNow,
                onClick = {
                    haptics.performHapticFeedback(if (recordingNow) HapticFeedbackType.ToggleOff else HapticFeedbackType.ToggleOn)
                    viewModel.toggleRecording()
                },
            )
        }
    }
    if (named) NamedSound(viewModel)
    // One place for the button and whatever comes with it.
    Box { TalkButton(viewModel.talk, talking, named) }
    ControlButtons(viewModel.controls, named)
}

/**
 * The lens and light of a camera that lets Vigil change them: a phone being a Vigil camera. The light
 * last, as it comes and goes with the lens.
 */
@Composable
private fun ControlButtons(cameraControls: ViewerControls, named: Boolean) {
    val controls by cameraControls.state.collectAsStateWithLifecycle()
    val haptics = LocalHapticFeedback.current
    controls.lens?.let { lens ->
        CaptureButton(
            VigilIcons.FlipCamera,
            stringResource(if (lens == DeviceCameraLens.Back) Res.string.lens_front else Res.string.lens_back),
            name = stringResource(Res.string.control_lens).takeIf { named },
            onClick = {
                haptics.performHapticFeedback(HapticFeedbackType.Confirm)
                cameraControls.switchLens()
            },
        )
    }
    controls.light?.let { on ->
        // A light that dims steps brighter until it's at its brightest, and the next press is off.
        val brighter = on && controls.lightLevel?.brighter != null
        val (label, haptic) = when {
            brighter -> Res.string.light_brighter to HapticFeedbackType.Confirm
            on -> Res.string.light_off to HapticFeedbackType.ToggleOff
            else -> Res.string.light_on to HapticFeedbackType.ToggleOn
        }
        CaptureButton(
            if (on) VigilIcons.FlashlightOn else VigilIcons.FlashlightOff,
            stringResource(label),
            name = stringResource(Res.string.control_light).takeIf { named },
            tint = VigilColors.Light.takeIf { on && !named },
            on = on,
            onClick = {
                haptics.performHapticFeedback(haptic)
                cameraControls.toggleLight()
            },
        )
    }
}

/**
 * [content] in a row going away from the corner, or [stacked] going up from it. Buttons with nothing to
 * show take no room.
 */
@Composable
private fun CaptureLayout(stacked: Boolean, modifier: Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val gap = 12.dp.roundToPx()
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val buttons = measurables.map { it.measure(loose) }.filter { it.width > 0 }
        val placed = if (stacked) buttons.asReversed() else buttons
        val gaps = gap * (placed.size - 1).coerceAtLeast(0)
        val width = if (stacked) placed.maxOfOrNull { it.width } ?: 0 else placed.sumOf { it.width } + gaps
        val height = if (stacked) placed.sumOf { it.height } + gaps else placed.maxOfOrNull { it.height } ?: 0
        layout(width, height) {
            var at = 0
            placed.forEach {
                if (stacked) {
                    it.placeRelative(0, at)
                    at += it.height + gap
                } else {
                    it.placeRelative(at, 0)
                    at += it.width + gap
                }
            }
        }
    }
}

/** Over the picture, or with its [name] below it. [tint] is for what isn't the colour of the rest. */
@Composable
private fun CaptureButton(
    icon: ImageVector,
    description: String,
    name: String?,
    onClick: () -> Unit,
    tint: Color? = null,
    on: Boolean = false,
    enabled: Boolean = true,
) {
    if (name != null) {
        NamedControl(icon, name, description, onClick, tint ?: MaterialTheme.colorScheme.onSurface, on, enabled)
        return
    }
    IconButton(
        onClick = onClick,
        enabled = enabled,
        colors = IconButtonDefaults.iconButtonColors(
            containerColor = VigilColors.Control,
            disabledContainerColor = VigilColors.ControlFaint,
        ),
        modifier = Modifier.size(56.dp).focusHighlight(CircleShape),
    ) {
        Icon(icon, contentDescription = description, tint = tint ?: Color.White, modifier = Modifier.size(28.dp).alpha(if (enabled) 1f else 0.4f))
    }
}

/** Stays on screen with the controls hidden: a recording shouldn't go on unnoticed. */
@Composable
internal fun RecordingChip(since: TimeMark) {
    var elapsed by remember(since) { mutableStateOf(since.elapsedNow()) }
    LaunchedEffect(since) {
        while (true) {
            elapsed = since.elapsedNow()
            delay(1.seconds)
        }
    }
    val pulse by rememberInfiniteTransition().animateFloat(
        initialValue = 1f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(tween(800, easing = LinearEasing), RepeatMode.Reverse),
    )
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier
            .background(VigilColors.Scrim, CircleShape)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Box(Modifier.size(10.dp).graphicsLayer { alpha = pulse }.clip(CircleShape).background(VigilColors.Record))
        Text(stringResource(Res.string.recording_indicator, formatElapsed(elapsed)), color = Color.White, style = MaterialTheme.typography.labelLarge)
    }
}

/** A blink of white, like a shutter, each time [count] goes up. */
@Composable
internal fun ShutterFlash(count: Int) {
    if (count == 0) return
    val flash = remember { Animatable(0f) }
    LaunchedEffect(count) {
        flash.snapTo(0.7f)
        flash.animateTo(0f, tween(250))
    }
    Box(Modifier.fillMaxSize().alpha(flash.value).background(Color.White))
}

private fun formatElapsed(elapsed: Duration): String {
    val seconds = elapsed.inWholeSeconds
    fun Long.pad() = toString().padStart(2, '0')
    val clock = "${(seconds / 60 % 60).pad()}:${(seconds % 60).pad()}"
    return if (seconds >= 3_600) "${seconds / 3_600}:$clock" else clock
}
