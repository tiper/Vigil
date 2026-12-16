package io.github.tiper.vigil.feature.recordings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.cancel
import io.github.tiper.vigil.core.ui.resources.delete
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.feature.recordings.resources.Res
import io.github.tiper.vigil.feature.recordings.resources.back_10
import io.github.tiper.vigil.feature.recordings.resources.camera_settings
import io.github.tiper.vigil.feature.recordings.resources.clip_15_minutes
import io.github.tiper.vigil.feature.recordings.resources.clip_1_minute
import io.github.tiper.vigil.feature.recordings.resources.clip_30_seconds
import io.github.tiper.vigil.feature.recordings.resources.clip_5_minutes
import io.github.tiper.vigil.feature.recordings.resources.delete_recordings
import io.github.tiper.vigil.feature.recordings.resources.delete_recordings_body
import io.github.tiper.vigil.feature.recordings.resources.delete_recordings_title
import io.github.tiper.vigil.feature.recordings.resources.forward_10
import io.github.tiper.vigil.feature.recordings.resources.next_event
import io.github.tiper.vigil.feature.recordings.resources.nothing_recorded_here
import io.github.tiper.vigil.feature.recordings.resources.pause
import io.github.tiper.vigil.feature.recordings.resources.play
import io.github.tiper.vigil.feature.recordings.resources.previous_event
import io.github.tiper.vigil.feature.recordings.resources.recordings_empty_body
import io.github.tiper.vigil.feature.recordings.resources.recordings_empty_title
import io.github.tiper.vigil.feature.recordings.resources.save_clip
import io.github.tiper.vigil.feature.recordings.resources.save_clip_body
import io.github.tiper.vigil.feature.recordings.resources.saving_clip
import io.github.tiper.vigil.feature.recordings.resources.speed
import io.github.tiper.vigil.feature.recordings.resources.speed_value
import io.github.tiper.vigil.feature.recordings.resources.zoom_in
import io.github.tiper.vigil.feature.recordings.resources.zoom_out
import io.github.tiper.vigil.ui.components.BackTopBar
import io.github.tiper.vigil.ui.components.ConfirmDialog
import io.github.tiper.vigil.ui.components.EmptyState
import io.github.tiper.vigil.ui.feed.AudioPlayer
import io.github.tiper.vigil.ui.feed.CameraFeedView
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.theme.VigilColors
import io.github.tiper.vigil.ui.time.formatDay
import io.github.tiper.vigil.ui.time.formatTimeOfDay
import io.github.tiper.vigil.ui.time.uses24HourClock
import io.github.tiper.vigil.ui.window.KeepScreenOn
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What [cameraId] was recorded doing: a timeline to move along, and the picture at the moment in its middle. */
@OptIn(ExperimentalTime::class)
@Composable
fun RecordingsScreen(
    cameraId: CameraId,
    onEditCamera: () -> Unit,
    onBack: () -> Unit,
    viewModel: RecordingsViewModel = assistedMetroViewModel<RecordingsViewModel, RecordingsViewModel.Factory> { create(cameraId) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val footage = state.timeline
    var saving by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var spanSeconds by rememberSaveable { mutableStateOf(1.hours.inWholeSeconds) }
    val hasFootage = footage?.segments?.isNotEmpty() == true

    Scaffold(
        topBar = {
            BackTopBar(state.camera?.name.orEmpty(), onBack) {
                if (hasFootage) {
                    if (state.saving) {
                        val description = stringResource(Res.string.saving_clip)
                        CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp).semantics { contentDescription = description }, strokeWidth = 2.dp)
                    } else {
                        IconButton(onClick = { saving = true }) { Icon(VigilIcons.Download, stringResource(Res.string.save_clip)) }
                    }
                    IconButton(onClick = { deleting = true }) { Icon(Icons.Default.Delete, stringResource(Res.string.delete_recordings)) }
                }
            }
        },
    ) { padding ->
        when {
            footage == null -> Unit
            !hasFootage -> EmptyState(
                VigilIcons.History,
                stringResource(Res.string.recordings_empty_title),
                stringResource(Res.string.recordings_empty_body),
                Modifier.padding(padding),
            ) {
                FilledTonalButton(onClick = onEditCamera) { Text(stringResource(Res.string.camera_settings)) }
            }
            else -> Column(Modifier.fillMaxSize().padding(padding)) {
                if (state.playing) KeepScreenOn()
                Box(Modifier.weight(1f).fillMaxWidth().background(Color.Black), contentAlignment = Alignment.Center) {
                    CameraFeedView(
                        viewModel.picture,
                        contentDescription = state.camera?.name,
                        modifier = Modifier.fillMaxSize(),
                        orientation = state.camera?.orientation ?: PictureOrientation(),
                    )
                    if (state.playing && state.speed == 1) AudioPlayer(viewModel.sound)
                    val position by viewModel.position.collectAsStateWithLifecycle()
                    if (!state.playing && position?.let { it in footage } == false) {
                        Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                            Text(
                                stringResource(Res.string.nothing_recorded_here),
                                color = Color.White,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier
                                    .background(VigilColors.Scrim, RoundedCornerShape(12.dp))
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                                    .semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                    }
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    Moment(viewModel)
                    Transport(viewModel, state)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.widthIn(max = 900.dp)) {
                        val span = spanSeconds.seconds
                        fun zoom(by: Double) {
                            spanSeconds = (span / by).coerceIn(SHORTEST_SPAN, LONGEST_SPAN).inWholeSeconds
                        }
                        IconButton(onClick = { zoom(0.5) }, enabled = span < LONGEST_SPAN) {
                            Icon(VigilIcons.Remove, stringResource(Res.string.zoom_out))
                        }
                        TimelineStrip(
                            footage,
                            state.events,
                            position = { viewModel.position.value },
                            span = span,
                            onScrub = viewModel::scrub,
                            onScrubEnd = viewModel::endScrub,
                            onSeek = viewModel::seek,
                            onZoom = { zoom(it.toDouble()) },
                            modifier = Modifier.weight(1f).height(72.dp),
                        )
                        IconButton(onClick = { zoom(2.0) }, enabled = span > SHORTEST_SPAN) {
                            Icon(Icons.Default.Add, stringResource(Res.string.zoom_in))
                        }
                    }
                }
            }
        }
    }

    if (saving) {
        SaveClipDialog(
            onSave = {
                saving = false
                viewModel.save(it)
            },
            onDismiss = { saving = false },
        )
    }
    if (deleting) {
        ConfirmDialog(
            title = stringResource(Res.string.delete_recordings_title),
            body = stringResource(Res.string.delete_recordings_body),
            confirm = stringResource(CoreRes.string.delete),
            dismiss = stringResource(CoreRes.string.cancel),
            onConfirm = {
                deleting = false
                viewModel.deleteAll()
            },
            onDismiss = { deleting = false },
            destructive = true,
        )
    }
}

/** The day and time on screen. On its own, so that playing only redraws this. */
@OptIn(ExperimentalTime::class)
@Composable
private fun Moment(viewModel: RecordingsViewModel) {
    val position by viewModel.position.collectAsStateWithLifecycle()
    Text(
        position?.let { "${formatDay(it)}  ${formatTimeOfDay(it, uses24HourClock(), seconds = true)}" }.orEmpty(),
        style = MaterialTheme.typography.titleMedium,
    )
}

@OptIn(ExperimentalTime::class)
@Composable
private fun Transport(viewModel: RecordingsViewModel, state: RecordingsUiState) {
    val position by viewModel.position.collectAsStateWithLifecycle()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        // Keeps the play button in the middle, opposite the speed.
        Box(Modifier.size(48.dp))
        TransportButton(VigilIcons.SkipPrevious, Res.string.previous_event, enabled = viewModel.hasEvent(next = false, position)) {
            viewModel.toEvent(next = false)
        }
        TransportButton(VigilIcons.FastRewind, Res.string.back_10) { viewModel.skip(-SKIP) }
        FilledIconButton(onClick = viewModel::toggle, modifier = Modifier.size(56.dp)) {
            if (state.playing) Icon(VigilIcons.Pause, stringResource(Res.string.pause)) else Icon(Icons.Default.PlayArrow, stringResource(Res.string.play))
        }
        TransportButton(VigilIcons.FastForward, Res.string.forward_10) { viewModel.skip(SKIP) }
        TransportButton(VigilIcons.SkipNext, Res.string.next_event, enabled = viewModel.hasEvent(next = true, position)) {
            viewModel.toEvent(next = true)
        }
        val speed = stringResource(Res.string.speed, state.speed)
        TextButton(onClick = viewModel::cycleSpeed, modifier = Modifier.size(48.dp).semantics { contentDescription = speed }) {
            Text(stringResource(Res.string.speed_value, state.speed), maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun TransportButton(icon: ImageVector, description: StringResource, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) { Icon(icon, stringResource(description)) }
}

@Composable
private fun SaveClipDialog(onSave: (Duration) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.save_clip)) },
        text = {
            Column {
                Text(stringResource(Res.string.save_clip_body), Modifier.padding(bottom = 8.dp))
                CLIPS.forEach { (length, name) ->
                    TextButton(onClick = { onSave(length) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(name)) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(CoreRes.string.cancel)) } },
    )
}

private val CLIPS = listOf(
    30.seconds to Res.string.clip_30_seconds,
    1.minutes to Res.string.clip_1_minute,
    5.minutes to Res.string.clip_5_minutes,
    15.minutes to Res.string.clip_15_minutes,
)

private val SKIP = 10.seconds
private val SHORTEST_SPAN = 1.minutes
private val LONGEST_SPAN = 24.hours
