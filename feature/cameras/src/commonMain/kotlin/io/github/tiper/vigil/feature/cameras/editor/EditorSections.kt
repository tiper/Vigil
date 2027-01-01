package io.github.tiper.vigil.feature.cameras.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.alerts_while_open
import io.github.tiper.vigil.domain.model.BackgroundRecording
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.MotionSensitivity
import io.github.tiper.vigil.domain.model.RecordingMode
import io.github.tiper.vigil.domain.model.Rotation
import io.github.tiper.vigil.domain.model.SoundSensitivity
import io.github.tiper.vigil.domain.model.TalkLoudness
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.camera_preview
import io.github.tiper.vigil.feature.cameras.resources.camera_preview_no_video
import io.github.tiper.vigil.feature.cameras.resources.camera_preview_none
import io.github.tiper.vigil.feature.cameras.resources.motion_alert_animals
import io.github.tiper.vigil.feature.cameras.resources.motion_alert_any
import io.github.tiper.vigil.feature.cameras.resources.motion_alert_for
import io.github.tiper.vigil.feature.cameras.resources.motion_alert_for_body
import io.github.tiper.vigil.feature.cameras.resources.motion_alert_lines
import io.github.tiper.vigil.feature.cameras.resources.motion_alert_people
import io.github.tiper.vigil.feature.cameras.resources.motion_alert_sounds
import io.github.tiper.vigil.feature.cameras.resources.motion_alert_vehicles
import io.github.tiper.vigil.feature.cameras.resources.motion_clips
import io.github.tiper.vigil.feature.cameras.resources.motion_clips_body
import io.github.tiper.vigil.feature.cameras.resources.motion_detection
import io.github.tiper.vigil.feature.cameras.resources.motion_detection_body
import io.github.tiper.vigil.feature.cameras.resources.motion_detection_onvif
import io.github.tiper.vigil.feature.cameras.resources.motion_detection_rtsp
import io.github.tiper.vigil.feature.cameras.resources.motion_sensitivity
import io.github.tiper.vigil.feature.cameras.resources.motion_zones
import io.github.tiper.vigil.feature.cameras.resources.motion_zones_none
import io.github.tiper.vigil.feature.cameras.resources.motion_zones_some
import io.github.tiper.vigil.feature.cameras.resources.picture_mirror
import io.github.tiper.vigil.feature.cameras.resources.picture_mirror_body
import io.github.tiper.vigil.feature.cameras.resources.picture_rotation
import io.github.tiper.vigil.feature.cameras.resources.recording_always
import io.github.tiper.vigil.feature.cameras.resources.recording_always_body
import io.github.tiper.vigil.feature.cameras.resources.recording_motion
import io.github.tiper.vigil.feature.cameras.resources.recording_motion_body
import io.github.tiper.vigil.feature.cameras.resources.recording_off
import io.github.tiper.vigil.feature.cameras.resources.recording_off_body
import io.github.tiper.vigil.feature.cameras.resources.recording_only_open
import io.github.tiper.vigil.feature.cameras.resources.recording_this_device
import io.github.tiper.vigil.feature.cameras.resources.recording_when_allowed
import io.github.tiper.vigil.feature.cameras.resources.recording_while_running
import io.github.tiper.vigil.feature.cameras.resources.sensitivity_high
import io.github.tiper.vigil.feature.cameras.resources.sensitivity_low
import io.github.tiper.vigil.feature.cameras.resources.sensitivity_medium
import io.github.tiper.vigil.feature.cameras.resources.sound_alerts
import io.github.tiper.vigil.feature.cameras.resources.sound_alerts_body
import io.github.tiper.vigil.feature.cameras.resources.sound_alerts_told_body
import io.github.tiper.vigil.feature.cameras.resources.sound_sensitivity_body
import io.github.tiper.vigil.feature.cameras.resources.talk_loudness
import io.github.tiper.vigil.feature.cameras.resources.talk_loudness_body
import io.github.tiper.vigil.feature.cameras.resources.talk_loudness_loud
import io.github.tiper.vigil.feature.cameras.resources.talk_loudness_max
import io.github.tiper.vigil.feature.cameras.resources.talk_loudness_normal
import io.github.tiper.vigil.feature.cameras.resources.talk_loudness_quiet
import io.github.tiper.vigil.ui.components.ActionRow
import io.github.tiper.vigil.ui.components.Hint
import io.github.tiper.vigil.ui.components.ProblemText
import io.github.tiper.vigil.ui.components.SwitchRow
import io.github.tiper.vigil.ui.feed.JpegImage
import io.github.tiper.vigil.ui.feed.title
import io.github.tiper.vigil.ui.notifications.NotificationsOffRow
import io.github.tiper.vigil.ui.notifications.alertsStopWhenLeft
import io.github.tiper.vigil.ui.notifications.rememberNotificationAccess
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/**
 * What the camera sees as the form has it, to check it's the right one and the right way up, and,
 * where a still shows, what's wrong with its video if that doesn't play.
 */
@Composable
internal fun CameraPreview(form: CameraForm, picture: suspend () -> ByteArray?, streamProblem: suspend () -> FeedFailure?) {
    var problem by remember { mutableStateOf<FeedFailure?>(null) }
    var jpeg by remember { mutableStateOf<ByteArray?>(null) }
    var asked by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(false) }
    // Another address or sign-in is tried once typing stops; the first look is at once.
    LaunchedEffect(form.url, form.protocol, form.username, form.password) {
        jpeg = null
        problem = null
        asked = false
        if (typing) delay(PREVIEW_PAUSE) else typing = true
        jpeg = picture()
        asked = true
        // Only where the still shows, the case it misleads.
        if (jpeg != null) problem = streamProblem()
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9).clip(MaterialTheme.shapes.medium).background(Color.Black),
    ) {
        when {
            jpeg != null -> JpegImage(jpeg, stringResource(Res.string.camera_preview), Modifier.fillMaxSize(), ContentScale.Fit, form.orientation)
            asked -> Text(stringResource(Res.string.camera_preview_none), color = Color.White, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(16.dp))
            else -> CircularProgressIndicator()
        }
    }
    problem?.let { ProblemText(stringResource(Res.string.camera_preview_no_video, it.title())) }
}

@Composable
internal fun TalkLoudnessSection(form: CameraForm, onChange: FormChange) {
    Text(stringResource(Res.string.talk_loudness), style = MaterialTheme.typography.labelLarge)
    SegmentedChoice(TalkLoudness.entries, form.talkLoudness, { loudness -> onChange { it.copy(talkLoudness = loudness) } }) { loudness ->
        Text(stringResource(loudness.label), maxLines = 1)
    }
    Text(
        stringResource(Res.string.talk_loudness_body),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun OrientationSection(form: CameraForm, onChange: FormChange) {
    Text(stringResource(Res.string.picture_rotation), style = MaterialTheme.typography.labelLarge)
    SegmentedChoice(
        Rotation.entries,
        form.orientation.rotation,
        { rotation -> onChange { it.copy(orientation = it.orientation.copy(rotation = rotation)) } },
    ) { Text("${it.degrees}°") }
    SwitchRow(
        stringResource(Res.string.picture_mirror),
        body = stringResource(Res.string.picture_mirror_body),
        checked = form.orientation.mirrored,
        onCheckedChange = { on -> onChange { it.copy(orientation = it.orientation.copy(mirrored = on)) } },
    )
}

@Composable
internal fun MotionSection(state: CameraEditorUiState, onChange: FormChange, onPaintZones: () -> Unit) {
    val form = state.form
    val cameraEvents = state.onvifInUse != null
    val notifications = rememberNotificationAccess()
    val available = state.canSpotMotion
    val enabled = available && form.motion.enabled
    SwitchRow(
        stringResource(Res.string.motion_detection),
        body = stringResource(
            when {
                cameraEvents -> Res.string.motion_detection_onvif
                available -> Res.string.motion_detection_body
                else -> Res.string.motion_detection_rtsp
            },
        ),
        checked = enabled,
        enabled = available,
        onCheckedChange = { on ->
            if (on) notifications.request()
            onChange { it.copy(motion = it.motion.copy(enabled = on)) }
        },
    )
    if (enabled && !notifications.allowed) NotificationsOffRow(notifications.openSettings)
    if (enabled && cameraEvents) {
        AlertKinds(state.detectionKinds, form.motion.alertFor) { kinds -> onChange { it.copy(motion = it.motion.copy(alertFor = kinds)) } }
    }
    // The camera's own detection has its own settings, in the camera.
    if (enabled && !cameraEvents) {
        Text(stringResource(Res.string.motion_sensitivity), style = MaterialTheme.typography.labelLarge)
        SegmentedChoice(
            MotionSensitivity.entries,
            form.motion.sensitivity,
            { sensitivity -> onChange { it.copy(motion = it.motion.copy(sensitivity = sensitivity)) } },
        ) { sensitivity ->
            Text(
                stringResource(
                    when (sensitivity) {
                        MotionSensitivity.Low -> Res.string.sensitivity_low
                        MotionSensitivity.Medium -> Res.string.sensitivity_medium
                        MotionSensitivity.High -> Res.string.sensitivity_high
                    },
                ),
            )
        }
        if (form.url.isNotBlank()) {
            ActionRow(
                title = stringResource(Res.string.motion_zones),
                body = stringResource(if (form.motion.ignored.isEmpty()) Res.string.motion_zones_none else Res.string.motion_zones_some),
                onClick = onPaintZones,
            )
        }
    }
}

/**
 * Alerts for what the camera hears: told by the camera itself where it says what it hears, as a
 * phone being a camera does, and otherwise listened for by Vigil on any camera that sends sound.
 */
@Composable
internal fun SoundSection(state: CameraEditorUiState, onChange: FormChange) {
    val told = Detection.Sound in state.detectionKinds
    if (!state.canHearSound && !told) return
    val form = state.form
    val notifications = rememberNotificationAccess()
    val sensitivity = form.motion.sound
    SwitchRow(
        stringResource(Res.string.sound_alerts),
        body = stringResource(if (told) Res.string.sound_alerts_told_body else Res.string.sound_alerts_body),
        checked = sensitivity != null,
        onCheckedChange = { on ->
            if (on) notifications.request()
            onChange { it.copy(motion = it.motion.copy(sound = if (on) SoundSensitivity.Medium else null)) }
        },
    )
    if (sensitivity == null) return
    // Motion detection says so already, when it's on.
    if (!notifications.allowed && !(state.canSpotMotion && form.motion.enabled)) NotificationsOffRow(notifications.openSettings)
    // Other cameras decide what they count as a sound; a Vigil phone says how loud each was, and this device chooses.
    if (told && !state.isVigilCamera) return
    Text(stringResource(Res.string.motion_sensitivity), style = MaterialTheme.typography.labelLarge)
    SegmentedChoice(
        SoundSensitivity.entries,
        sensitivity,
        { chosen -> onChange { it.copy(motion = it.motion.copy(sound = chosen)) } },
    ) { level ->
        Text(
            stringResource(
                when (level) {
                    SoundSensitivity.Low -> Res.string.sensitivity_low
                    SoundSensitivity.Medium -> Res.string.sensitivity_medium
                    SoundSensitivity.High -> Res.string.sensitivity_high
                },
            ),
        )
    }
    Text(
        stringResource(Res.string.sound_sensitivity_body),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Nobody would guess from a switch that's on that its alerts stop when Vigil is left. */
@Composable
internal fun AlertsWhileOpenNote(state: CameraEditorUiState) {
    val alerts = state.form.motion.enabled || state.form.motion.sound != null
    if (alerts && alertsStopWhenLeft) Hint(stringResource(CoreRes.string.alerts_while_open))
}

/** A video of each event, whatever was seen or heard. */
@Composable
internal fun EventClipsSection(state: CameraEditorUiState, onChange: FormChange) {
    val form = state.form
    val alerts = (state.canSpotMotion && form.motion.enabled) || (state.canHearSound && form.motion.sound != null)
    if (!alerts || !state.savesClips || form.protocol != Protocol.Rtsp) return
    SwitchRow(
        stringResource(Res.string.motion_clips),
        body = stringResource(Res.string.motion_clips_body),
        checked = form.motion.clips,
        onCheckedChange = { on -> onChange { it.copy(motion = it.motion.copy(clips = on)) } },
    )
}

/**
 * What alerts, of what the camera can tell apart. Not offered for a camera that can't, unless
 * something was chosen before: it still holds, and has to be there to take back.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AlertKinds(reported: List<Detection>, chosen: Set<Detection>, onChoose: (Set<Detection>) -> Unit) {
    val kinds = Detection.named.filter { it in reported || it in chosen }
    if (kinds.isEmpty()) return
    Text(stringResource(Res.string.motion_alert_for), style = MaterialTheme.typography.labelLarge)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(chosen.isEmpty(), onClick = { onChoose(emptySet()) }, label = { Text(stringResource(Res.string.motion_alert_any)) })
        kinds.forEach { kind ->
            FilterChip(
                selected = kind in chosen,
                onClick = { onChoose(if (kind in chosen) chosen - kind else chosen + kind) },
                label = {
                    Text(
                        stringResource(
                            when (kind) {
                                Detection.Person -> Res.string.motion_alert_people
                                Detection.Vehicle -> Res.string.motion_alert_vehicles
                                Detection.Animal -> Res.string.motion_alert_animals
                                Detection.Sound -> Res.string.motion_alert_sounds
                                else -> Res.string.motion_alert_lines
                            },
                        ),
                    )
                },
            )
        }
    }
    Text(
        stringResource(Res.string.motion_alert_for_body),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Whether this device records the camera by itself, and what to expect of that here. */
@Composable
internal fun RecordingSection(state: CameraEditorUiState, by: BackgroundRecording, onChange: FormChange) {
    val form = state.form
    SegmentedChoice(
        RecordingMode.entries.filter { it != RecordingMode.Motion || state.canSpotMotion },
        form.recording,
        { mode -> onChange { it.copy(recording = mode) } },
    ) { mode ->
        Text(stringResource(mode.label))
    }
    val notes = listOfNotNull(
        when (form.recording) {
            RecordingMode.Off -> Res.string.recording_off_body
            RecordingMode.Motion -> Res.string.recording_motion_body
            RecordingMode.Always -> Res.string.recording_always_body
        },
        when (by.takeIf { form.recording != RecordingMode.Off }) {
            BackgroundRecording.WhileRunning -> Res.string.recording_while_running
            BackgroundRecording.WhenAllowed -> Res.string.recording_when_allowed
            BackgroundRecording.Never -> Res.string.recording_only_open
            null -> null
        },
        Res.string.recording_this_device.takeIf { form.recording != RecordingMode.Off },
    )
    notes.forEach {
        Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal val TalkLoudness.label: StringResource
    get() = when (this) {
        TalkLoudness.Quiet -> Res.string.talk_loudness_quiet
        TalkLoudness.Normal -> Res.string.talk_loudness_normal
        TalkLoudness.Loud -> Res.string.talk_loudness_loud
        TalkLoudness.Max -> Res.string.talk_loudness_max
    }

internal val RecordingMode.label: StringResource
    get() = when (this) {
        RecordingMode.Off -> Res.string.recording_off
        RecordingMode.Motion -> Res.string.recording_motion
        RecordingMode.Always -> Res.string.recording_always
    }

/** One of [options], across the whole width. */
@Composable
internal fun <T> SegmentedChoice(options: List<T>, selected: T, onSelect: (T) -> Unit, label: @Composable (T) -> Unit) {
    // All as tall as the one whose name takes two lines, in a language or a size of text where one does.
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
                // Its colour says which is chosen. A tick beside it would push longer names onto a second line.
                icon = {},
                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
                modifier = Modifier.fillMaxHeight(),
            ) { ProvideTextStyle(LocalTextStyle.current.copy(textAlign = TextAlign.Center)) { label(option) } }
        }
    }
}

/** How long typing has to stop for before the preview tries what was typed. */
private val PREVIEW_PAUSE = 500.milliseconds
