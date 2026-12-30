package io.github.tiper.vigil.feature.recordings

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.back
import io.github.tiper.vigil.core.ui.resources.cancel
import io.github.tiper.vigil.core.ui.resources.delete
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageTimeline
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.feature.recordings.resources.Res
import io.github.tiper.vigil.feature.recordings.resources.back_10
import io.github.tiper.vigil.feature.recordings.resources.camera_settings
import io.github.tiper.vigil.feature.recordings.resources.choose_day
import io.github.tiper.vigil.feature.recordings.resources.clip_15_minutes
import io.github.tiper.vigil.feature.recordings.resources.clip_1_minute
import io.github.tiper.vigil.feature.recordings.resources.clip_30_seconds
import io.github.tiper.vigil.feature.recordings.resources.clip_5_minutes
import io.github.tiper.vigil.feature.recordings.resources.delete_recordings
import io.github.tiper.vigil.feature.recordings.resources.delete_recordings_body
import io.github.tiper.vigil.feature.recordings.resources.delete_recordings_title
import io.github.tiper.vigil.feature.recordings.resources.forward_10
import io.github.tiper.vigil.feature.recordings.resources.go_to_day
import io.github.tiper.vigil.feature.recordings.resources.next_event
import io.github.tiper.vigil.feature.recordings.resources.nothing_recorded_here
import io.github.tiper.vigil.feature.recordings.resources.previous_event
import io.github.tiper.vigil.feature.recordings.resources.recording_unreadable
import io.github.tiper.vigil.feature.recordings.resources.recordings_empty_body
import io.github.tiper.vigil.feature.recordings.resources.recordings_empty_title
import io.github.tiper.vigil.feature.recordings.resources.recordings_title
import io.github.tiper.vigil.feature.recordings.resources.recordings_unreadable_body
import io.github.tiper.vigil.feature.recordings.resources.recordings_unreadable_title
import io.github.tiper.vigil.feature.recordings.resources.save_clip
import io.github.tiper.vigil.feature.recordings.resources.save_clip_body
import io.github.tiper.vigil.feature.recordings.resources.saving_clip
import io.github.tiper.vigil.feature.recordings.resources.speed
import io.github.tiper.vigil.feature.recordings.resources.speed_caught_up
import io.github.tiper.vigil.feature.recordings.resources.speed_value
import io.github.tiper.vigil.feature.recordings.resources.zoom_in
import io.github.tiper.vigil.feature.recordings.resources.zoom_out
import io.github.tiper.vigil.ui.chrome.ChromeFade
import io.github.tiper.vigil.ui.chrome.ChromeState
import io.github.tiper.vigil.ui.chrome.HoldWhile
import io.github.tiper.vigil.ui.chrome.chromeActivity
import io.github.tiper.vigil.ui.chrome.rememberChromeState
import io.github.tiper.vigil.ui.components.BackTopBar
import io.github.tiper.vigil.ui.components.ConfirmDialog
import io.github.tiper.vigil.ui.components.EmptyState
import io.github.tiper.vigil.ui.components.PlayButton
import io.github.tiper.vigil.ui.components.shadeFromBottom
import io.github.tiper.vigil.ui.components.shadeFromTop
import io.github.tiper.vigil.ui.feed.AudioPlayer
import io.github.tiper.vigil.ui.feed.CameraFeedView
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.input.LastInput
import io.github.tiper.vigil.ui.input.lastInput
import io.github.tiper.vigil.ui.theme.VigilColors
import io.github.tiper.vigil.ui.theme.VigilTheme
import io.github.tiper.vigil.ui.time.currentTimeZone
import io.github.tiper.vigil.ui.time.formatDay
import io.github.tiper.vigil.ui.time.formatTimeOfDay
import io.github.tiper.vigil.ui.time.uses24HourClock
import io.github.tiper.vigil.ui.window.ImmersiveMode
import io.github.tiper.vigil.ui.window.KeepScreenOn
import io.github.tiper.vigil.ui.window.SHORT_WINDOW
import io.github.tiper.vigil.ui.window.windowIsShort
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

/** What [cameraId] was recorded doing: a timeline to move along, and the picture at the moment in its middle. */
@OptIn(ExperimentalTime::class)
@Composable
fun RecordingsScreen(
    cameraId: CameraId,
    onEditCamera: () -> Unit,
    onBack: () -> Unit,
    /** When the event to open at was; `null` for the last moments recorded. */
    at: Instant? = null,
    viewModel: RecordingsViewModel = assistedMetroViewModel<RecordingsViewModel, RecordingsViewModel.Factory> { create(cameraId, at) },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val footage = state.timeline
    // When the clip being asked for starts: the moment on screen then, not the one when its length is chosen.
    var saving by rememberSaveable { mutableStateOf<Long?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    var choosingDay by rememberSaveable { mutableStateOf(false) }
    var spanSeconds by rememberSaveable { mutableStateOf(1.hours.inWholeSeconds) }
    val hasFootage = footage?.segments?.isNotEmpty() == true

    val window = LocalWindowInfo.current.containerDpSize
    val keys = lastInput == LastInput.Keys
    // A phone on its side has no height to spare, so the picture gets all of it, with the rest over it. A TV has enough
    // for both: a remote is always on one of the buttons, so there they would never get out of the picture's way.
    val sideways = hasFootage && window.width > window.height && window.height < (if (keys) SHORT_WINDOW else ROOM_FOR_BOTH)
    val chrome = rememberChromeState()
    val pinned = !sideways || !state.playing || keys
    SideEffect { chrome.pinned = pinned }
    chrome.HoldWhile(saving != null || deleting || choosingDay)
    LaunchedEffect(pinned, sideways) { if (pinned) chrome.show() }
    val picture = remember { movableContentOf { modifier: Modifier -> FootagePicture(viewModel, modifier) } }
    val actions: @Composable RowScope.() -> Unit = {
        if (hasFootage) {
            if (state.saving) {
                val description = stringResource(Res.string.saving_clip)
                CircularProgressIndicator(Modifier.padding(12.dp).size(24.dp).semantics { contentDescription = description }, strokeWidth = 2.dp)
            } else {
                IconButton(onClick = { saving = viewModel.position.value?.toEpochMilliseconds() }) { Icon(VigilIcons.Download, stringResource(Res.string.save_clip)) }
            }
            IconButton(onClick = { deleting = true }) { Icon(Icons.Default.Delete, stringResource(Res.string.delete_recordings)) }
        }
    }
    val title = state.camera?.let { stringResource(Res.string.recordings_title, it.name) }.orEmpty()
    val controls: @Composable (Modifier, overPicture: Boolean) -> Unit = { modifier, overPicture ->
        if (footage != null) {
            Controls(viewModel, state, footage, spanSeconds.seconds, onSpan = { spanSeconds = it.inWholeSeconds }, onChooseDay = { choosingDay = true }, overPicture, modifier)
        }
    }

    if (sideways) {
        SidewaysRecording(
            chrome,
            title,
            onBack,
            actions,
            picture = picture,
            controls = { controls(it, true) },
        )
    } else {
        Scaffold(topBar = { BackTopBar(title, onBack, actions) }) { padding ->
            when {
                footage == null -> Unit
                footage.isUnreadable -> EmptyState(
                    Icons.Default.Warning,
                    stringResource(Res.string.recordings_unreadable_title),
                    stringResource(Res.string.recordings_unreadable_body),
                    Modifier.padding(padding),
                )
                !hasFootage -> EmptyState(
                    VigilIcons.History,
                    stringResource(Res.string.recordings_empty_title),
                    stringResource(Res.string.recordings_empty_body),
                    Modifier.padding(padding),
                ) {
                    FilledTonalButton(onClick = onEditCamera) { Text(stringResource(Res.string.camera_settings)) }
                }
                else -> Column(Modifier.fillMaxSize().padding(padding)) {
                    picture(Modifier.weight(1f).fillMaxWidth())
                    controls(Modifier, false)
                }
            }
        }
    }

    if (choosingDay && footage != null) {
        // The day it opens on, which playing on doesn't move.
        val now = remember { viewModel.position.value }
        DayDialog(footage, now, onChoose = {
            choosingDay = false
            viewModel.seek(it)
        }, onDismiss = { choosingDay = false })
    }
    saving?.let { from ->
        SaveClipDialog(
            onSave = {
                saving = null
                viewModel.save(it, Instant.fromEpochMilliseconds(from))
            },
            onDismiss = { saving = null },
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

/** The picture on the whole of a screen on its side, with everything else over it until it's left alone. */
@Composable
private fun SidewaysRecording(
    chrome: ChromeState,
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit,
    picture: @Composable (Modifier) -> Unit,
    controls: @Composable (Modifier) -> Unit,
) {
    if (!chrome.visible) ImmersiveMode()
    // Over a picture it's always white on dark.
    VigilTheme(darkTheme = true) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            Box(Modifier.fillMaxSize().background(Color.Black).chromeActivity(chrome)) {
                picture(Modifier.fillMaxSize().pointerInput(chrome) { detectTapGestures { chrome.toggle() } })
                ChromeFade(chrome.visible, Modifier.align(Alignment.TopCenter)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .shadeFromTop()
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                            .padding(bottom = 16.dp),
                    ) {
                        IconButton(onClick = onBack) { Icon(VigilIcons.Back, stringResource(CoreRes.string.back)) }
                        Text(
                            title,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).semantics { heading() },
                        )
                        actions()
                    }
                }
                ChromeFade(chrome.visible, Modifier.align(Alignment.BottomCenter)) {
                    controls(
                        Modifier
                            .shadeFromBottom(alpha = 0.8f)
                            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                            .padding(top = 24.dp),
                    )
                }
            }
        }
    }
}

/** The picture at the moment on screen, or that there is none. */
@OptIn(ExperimentalTime::class)
@Composable
private fun FootagePicture(viewModel: RecordingsViewModel, modifier: Modifier) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    if (state.playing) KeepScreenOn()
    val position by viewModel.position.collectAsStateWithLifecycle()
    Box(modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        CameraFeedView(
            // With nothing open, as after Delete all, what was playing stops and its last picture goes.
            if (position == null) emptyFlow() else viewModel.picture,
            contentDescription = state.camera?.name,
            modifier = Modifier.fillMaxSize(),
            orientation = state.camera?.orientation ?: PictureOrientation(),
        )
        // Caught up with a recording still being made, it plays at normal speed, whatever speed was chosen. Only then: sound
        // that comes late after a stall, faster than normal, mustn't be heard.
        if (state.playing && (state.speed == 1 || viewModel.isCaughtUp(position))) AudioPlayer(viewModel.sound)
        val isUnreadable by viewModel.isUnreadable.collectAsStateWithLifecycle()
        val footage = state.timeline
        val missing = when {
            !state.playing && footage != null && position?.let { it in footage } == false -> Res.string.nothing_recorded_here
            !state.playing && isUnreadable -> Res.string.recording_unreadable
            else -> null
        }
        if (missing != null) {
            Box(Modifier.fillMaxSize().background(Color.Black), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(missing),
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
}

/** When it is, the buttons, and the timeline, a stretch [span] wide. */
@Composable
private fun Controls(
    viewModel: RecordingsViewModel,
    state: RecordingsUiState,
    footage: FootageTimeline,
    span: Duration,
    onSpan: (Duration) -> Unit,
    onChooseDay: () -> Unit,
    overPicture: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        // Read only where the timeline draws and describes itself, since it moves many times a second.
        val position = viewModel.position.collectAsStateWithLifecycle()
        Moment({ position.value }, overPicture, onChooseDay)
        Transport(viewModel, state, position)
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.widthIn(max = 900.dp).padding(top = 8.dp)) {
            fun zoom(by: Double) = onSpan((span / by).coerceIn(SHORTEST_SPAN, LONGEST_SPAN))
            IconButton(onClick = { zoom(0.5) }, enabled = span < LONGEST_SPAN) {
                Icon(VigilIcons.Remove, stringResource(Res.string.zoom_out))
            }
            TimelineStrip(
                footage,
                state.events,
                position = { position.value },
                playing = state.playing,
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

/** The day and time on screen, which is also the way to another day. On its own, so that playing only redraws this, and only once a second. */
@OptIn(ExperimentalTime::class)
@Composable
private fun Moment(position: () -> Instant?, overPicture: Boolean, onChooseDay: () -> Unit) {
    val is24Hour = uses24HourClock()
    val chooseDay = stringResource(Res.string.choose_day)
    val second by remember(position) { derivedStateOf { position()?.epochSeconds } }
    val text = remember(second, is24Hour) {
        second?.let(Instant::fromEpochSeconds)?.let { "${formatDay(it)}  ${formatTimeOfDay(it, is24Hour, seconds = true)}" }.orEmpty()
    }
    TextButton(
        onClick = onChooseDay,
        colors = ButtonDefaults.textButtonColors(contentColor = LocalContentColor.current),
        modifier = Modifier.semantics { onClick(chooseDay, null) },
    ) {
        Text(
            text,
            // A picture may be as bright as the words.
            style = MaterialTheme.typography.titleMedium.copy(shadow = Shadow(Color.Black, blurRadius = 8f).takeIf { overPicture }),
            // The arrow keeps its size, however long the words get.
            modifier = Modifier.weight(1f, fill = false).semantics { contentDescription = "$text, $chooseDay" },
        )
        Icon(Icons.Default.ArrowDropDown, contentDescription = null)
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun Transport(viewModel: RecordingsViewModel, state: RecordingsUiState, position: State<Instant?>) {
    val hasPrevious by remember(viewModel, state.events) { derivedStateOf { viewModel.hasEvent(next = false, position.value) } }
    val hasNext by remember(viewModel, state.events) { derivedStateOf { viewModel.hasEvent(next = true, position.value) } }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        // Keeps the play button in the middle, opposite the speed.
        Box(Modifier.size(48.dp))
        TransportButton(VigilIcons.SkipPrevious, Res.string.previous_event, enabled = hasPrevious) {
            viewModel.toEvent(next = false)
        }
        TransportButton(VigilIcons.FastRewind, Res.string.back_10) { viewModel.skip(-SKIP) }
        PlayButton(state.playing, onClick = viewModel::toggle)
        TransportButton(VigilIcons.FastForward, Res.string.forward_10) { viewModel.skip(SKIP) }
        TransportButton(VigilIcons.SkipNext, Res.string.next_event, enabled = hasNext) {
            viewModel.toEvent(next = true)
        }
        // Saying 2× or 4× there would mislead: playing can go no faster than the recording is made.
        val caughtUp by remember(viewModel, state.timeline, state.playing) { derivedStateOf { viewModel.isCaughtUp(position.value) } }
        val speed = if (caughtUp) stringResource(Res.string.speed_caught_up) else stringResource(Res.string.speed, state.speed)
        TextButton(
            onClick = viewModel::cycleSpeed,
            enabled = !caughtUp,
            colors = ButtonDefaults.textButtonColors(
                contentColor = LocalContentColor.current,
                // Dimmed like the icon buttons beside it.
                disabledContentColor = IconButtonDefaults.iconButtonColors().disabledContentColor,
            ),
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.defaultMinSize(48.dp, 48.dp),
        ) {
            Text(stringResource(Res.string.speed_value, if (caughtUp) 1 else state.speed), maxLines = 1, softWrap = false, modifier = Modifier.semantics { contentDescription = speed })
        }
    }
}

@Composable
private fun TransportButton(icon: ImageVector, description: StringResource, enabled: Boolean = true, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) { Icon(icon, stringResource(description)) }
}

@Composable
private fun SaveClipDialog(onSave: (Duration) -> Unit, onDismiss: () -> Unit) {
    // On a phone on its side, the lengths come first and side by side: the last ones would be out of sight with nothing to say so.
    val short = windowIsShort()
    val body = @Composable { Text(stringResource(Res.string.save_clip_body), Modifier.padding(vertical = 8.dp)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.save_clip)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!short) body()
                CLIPS.chunked(if (short) 2 else 1).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        row.forEach { (length, name) ->
                            TextButton(onClick = { onSave(length) }, contentPadding = PaddingValues(0.dp)) {
                                Text(stringResource(name), if (short) Modifier.widthIn(min = 112.dp) else Modifier.fillMaxWidth())
                            }
                        }
                    }
                }
                if (short) body()
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(CoreRes.string.cancel)) } },
    )
}

/** Goes to the start of a day. Only those with something recorded can be chosen. */
@OptIn(ExperimentalTime::class, ExperimentalMaterial3Api::class)
@Composable
private fun DayDialog(footage: FootageTimeline, now: Instant?, onChoose: (Instant) -> Unit, onDismiss: () -> Unit) {
    val zone = currentTimeZone()
    // The calendar speaks in days of UTC.
    fun calendarDay(at: Instant) = at.toLocalDateTime(zone).date.atStartOfDayIn(TimeZone.UTC).toEpochMilliseconds()
    val end = footage.end ?: return
    val recorded = remember(footage) {
        footage.stretches.flatMapTo(mutableSetOf()) { calendarDay(it.start)..calendarDay(it.endInclusive) step 1.days.inWholeMilliseconds }
    }
    // On a phone held sideways the calendar alone is taller than the screen.
    val short = LocalWindowInfo.current.containerDpSize.height < ROOM_FOR_BOTH
    val calendar = rememberDatePickerState(
        initialSelectedDateMillis = calendarDay(now ?: end),
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis in recorded
        },
    )
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(
                onClick = {
                    val day = calendar.selectedDateMillis ?: return@TextButton
                    val midnight = Instant.fromEpochMilliseconds(day).toLocalDateTime(TimeZone.UTC).date.atStartOfDayIn(zone)
                    // The first thing recorded that day, rather than an empty midnight.
                    onChoose(footage.stretches.firstOrNull { it.endInclusive > midnight }?.start?.coerceAtLeast(midnight) ?: midnight)
                },
                enabled = calendar.selectedDateMillis != null,
            ) { Text(stringResource(Res.string.go_to_day)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(CoreRes.string.cancel)) } },
    ) {
        DatePicker(
            calendar,
            modifier = Modifier.verticalScroll(rememberScrollState()),
            title = if (short) null else ({ DatePickerDefaults.DatePickerTitle(calendar.displayMode, Modifier.padding(start = 24.dp, end = 12.dp, top = 16.dp)) }),
            headline = if (short) null else ({ DatePickerDefaults.DatePickerHeadline(calendar.selectedDateMillis, calendar.displayMode, remember { DatePickerDefaults.dateFormatter() }, Modifier.padding(start = 24.dp, end = 12.dp, bottom = 12.dp)) }),
            showModeToggle = false,
            colors = DatePickerDefaults.colors(selectedDayContainerColor = VigilColors.Amber, selectedDayContentColor = VigilColors.OnAmber),
        )
    }
}

/** Below this much height, the picture and its controls don't both fit. */
private val ROOM_FOR_BOTH = 600.dp

private val CLIPS = listOf(
    30.seconds to Res.string.clip_30_seconds,
    1.minutes to Res.string.clip_1_minute,
    5.minutes to Res.string.clip_5_minutes,
    15.minutes to Res.string.clip_15_minutes,
)

private val SKIP = 10.seconds
private val SHORTEST_SPAN = 1.minutes
private val LONGEST_SPAN = 24.hours
