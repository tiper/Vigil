package io.github.tiper.vigil.feature.viewer

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.motion.Happening
import io.github.tiper.vigil.feature.viewer.resources.Res
import io.github.tiper.vigil.feature.viewer.resources.all_events
import io.github.tiper.vigil.feature.viewer.resources.move_camera
import io.github.tiper.vigil.feature.viewer.resources.move_camera_hint
import io.github.tiper.vigil.feature.viewer.resources.ptz_presets
import io.github.tiper.vigil.feature.viewer.resources.recordings
import io.github.tiper.vigil.feature.viewer.resources.set_up_alerts
import io.github.tiper.vigil.feature.viewer.resources.today
import io.github.tiper.vigil.feature.viewer.resources.today_alerts_off
import io.github.tiper.vigil.feature.viewer.resources.today_nothing
import io.github.tiper.vigil.ui.chrome.ChromeState
import io.github.tiper.vigil.ui.components.Hint
import io.github.tiper.vigil.ui.components.SCREEN_MARGIN
import io.github.tiper.vigil.ui.feed.PictureGrabber
import io.github.tiper.vigil.ui.focus.focusHighlight
import io.github.tiper.vigil.ui.motion.EventThumbnail
import io.github.tiper.vigil.ui.motion.label
import io.github.tiper.vigil.ui.motion.times
import io.github.tiper.vigil.ui.theme.VigilColors
import io.github.tiper.vigil.ui.time.formatHour
import io.github.tiper.vigil.ui.time.uses24HourClock
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource

/** What goes below the picture on an upright screen: what the camera can do, by name, and what it saw today. */
@Composable
internal fun ViewerPanel(
    viewModel: CameraViewerViewModel,
    grabber: PictureGrabber,
    chrome: ChromeState,
    talking: Talking?,
    presets: PresetQuestions,
    place: LazyListState,
    /** Whether the buttons that move the camera are out. */
    moving: Boolean,
    onMoving: (Boolean) -> Unit,
    canMove: Boolean,
    canSavePresets: Boolean,
    onSnapshot: () -> Unit,
    onSetUpAlerts: () -> Unit,
    onRecordings: (() -> Unit)?,
    /** Opens one event, or all of them for `null`. */
    onEvents: (MotionEvent?) -> Unit,
) {
    val day by viewModel.day.collectAsStateWithLifecycle()
    // Read where the bar draws it: one being recorded grows while nothing else here changes.
    val recorded = viewModel.recordedToday.collectAsStateWithLifecycle()
    val isRecorded by remember { derivedStateOf { recorded.value?.isNotEmpty() } }
    val alertsOn by viewModel.alertsOn.collectAsStateWithLifecycle()
    val bottom = WindowInsets.safeDrawing.asPaddingValues().calculateBottomPadding()
    LazyColumn(Modifier.fillMaxSize(), place, contentPadding = PaddingValues(top = 16.dp, bottom = bottom + 16.dp)) {
        item(key = "controls") { NamedControls(viewModel, grabber, talking, onSnapshot) }
        if (canMove) item(key = "move") { MoveCamera(viewModel.ptz, moving, onMoving, canSavePresets, chrome, presets) }
        item(key = "today") { TodayHeader(onRecordings) }
        val today = day ?: return@LazyColumn
        val hasFootage = isRecorded ?: return@LazyColumn
        if (today.marks.isNotEmpty() || hasFootage) {
            item(key = "day") { DayBar(today.marks, { recorded.value.orEmpty() }, onRecordings.takeIf { hasFootage }, Modifier.padding(horizontal = SCREEN_MARGIN)) }
        }
        items(today.happenings, key = { "event ${it.earliest.id}" }) { happening ->
            HappeningRow(happening, viewModel::eventPicture) { onEvents(happening.latest) }
        }
        item(key = "more") {
            if (today.happenings.isEmpty()) {
                Hint(
                    stringResource(if (alertsOn == false) Res.string.today_alerts_off else Res.string.today_nothing),
                    Modifier.padding(horizontal = SCREEN_MARGIN, vertical = 8.dp),
                )
            }
            // Both start where the text above them does, their own margin included.
            Row(Modifier.padding(horizontal = SCREEN_MARGIN - 12.dp)) {
                if (alertsOn == false) TextButton(onClick = onSetUpAlerts) { Text(stringResource(Res.string.set_up_alerts)) }
                TextButton(onClick = { onEvents(null) }) { Text(stringResource(Res.string.all_events)) }
            }
        }
    }
}

/** Three to a row, making room for a fourth once the camera says it can do more. */
@Composable
private fun NamedControls(viewModel: CameraViewerViewModel, grabber: PictureGrabber, talking: Talking?, onSnapshot: () -> Unit) {
    val speaker by viewModel.talk.speaker.collectAsStateWithLifecycle()
    val controls by viewModel.controls.state.collectAsStateWithLifecycle()
    val more = speaker != null || controls.lens != null || controls.light != null
    val perRow by animateFloatAsState(if (more) MOST_PER_ROW.toFloat() else 3f)
    Layout(
        content = { CameraActions(viewModel, grabber, talking, named = true, onSnapshot) },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
    ) { measurables, constraints ->
        val cell = (constraints.maxWidth / perRow).roundToInt()
        // What the camera doesn't have takes no room.
        val rows = measurables.map { it.measure(Constraints(maxWidth = cell)) }.filter { it.width > 0 }.chunked(if (more) MOST_PER_ROW else 3)
        val gap = 12.dp.roundToPx()
        val heights = rows.map { row -> row.maxOf { it.height } }
        layout(constraints.maxWidth, heights.sum() + gap * (rows.size - 1).coerceAtLeast(0)) {
            var top = 0
            rows.forEachIndexed { index, row ->
                row.forEachIndexed { column, control -> control.placeRelative(cell * column + (cell - control.width) / 2, top) }
                top += heights[index] + gap
            }
        }
    }
}

private const val MOST_PER_ROW = 4

/** Says the camera moves, which the picture can't, with buttons for anyone who'd rather not drag it. */
@Composable
private fun MoveCamera(ptz: ViewerPtz, open: Boolean, onOpen: (Boolean) -> Unit, canSavePresets: Boolean, chrome: ChromeState, presets: PresetQuestions) {
    Column(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .focusHighlight()
                .clickable(role = Role.Button) { onOpen(!open) }
                .semantics {
                    if (open) collapse { onOpen(false); true } else expand { onOpen(true); true }
                }
                .heightIn(min = 56.dp)
                .padding(horizontal = SCREEN_MARGIN, vertical = 8.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(Res.string.move_camera), style = MaterialTheme.typography.titleMedium)
                Hint(stringResource(Res.string.move_camera_hint))
            }
            Icon(if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, contentDescription = null)
        }
        AnimatedVisibility(open) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                PtzPad(ptz)
                PresetsMenu(ptz, canSavePresets, chrome, presets) { onClick ->
                    TextButton(onClick = onClick, modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(Res.string.ptz_presets)) }
                }
            }
        }
        // Out of what folds: the picture and the keys move the camera with the buttons away too.
        MoveFailure(ptz, Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp))
    }
}

@Composable
private fun TodayHeader(onRecordings: (() -> Unit)?) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = SCREEN_MARGIN, top = 12.dp, end = SCREEN_MARGIN - 12.dp),
    ) {
        Text(
            stringResource(Res.string.today),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.weight(1f).semantics { heading() },
        )
        if (onRecordings != null) TextButton(onClick = onRecordings) { Text(stringResource(Res.string.recordings)) }
    }
}

/** The day from midnight to midnight: what was recorded, and when something was seen. The list below says the same in words, and the button above opens the same recordings. */
@Composable
private fun DayBar(marks: List<Float>, recorded: () -> List<ClosedRange<Float>>, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val is24Hour = uses24HourClock()
    Column(modifier.fillMaxWidth().padding(bottom = 8.dp).clearAndSetSemantics {}) {
        Canvas(Modifier.fillMaxWidth().height(28.dp).clip(RoundedCornerShape(8.dp)).then(if (onClick != null) Modifier.pointerInput(onClick) { detectTapGestures { onClick() } } else Modifier)) {
            drawRect(colors.surfaceContainerHighest)
            val thinnest = 2.dp.toPx()
            recorded().forEach {
                val width = ((it.endInclusive - it.start) * size.width).coerceAtLeast(thinnest)
                drawRect(colors.tertiaryContainer, Offset(it.start * size.width, 0f), Size(width, size.height))
            }
            marks.forEach {
                val left = (it * size.width - thinnest / 2).coerceIn(0f, size.width - thinnest)
                drawRect(colors.tertiary, Offset(left, 0f), Size(thinnest, size.height))
            }
        }
        Row(Modifier.padding(top = 4.dp)) {
            QUARTERS.forEach {
                Text(
                    formatHour(it, is24Hour),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.onSurfaceVariant,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

private val QUARTERS = listOf(0, 6, 12, 18)

@Composable
private fun HappeningRow(happening: Happening, picture: suspend (MotionEvent) -> ByteArray?, onClick: () -> Unit) {
    val event = happening.latest
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.fillMaxWidth().focusHighlight().clickable(onClick = onClick).padding(horizontal = SCREEN_MARGIN, vertical = 6.dp),
    ) {
        EventThumbnail(event, 96.dp, picture)
        Column {
            Text(event.detection.label(), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(happening.times(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * The look of a control below the picture: a round button with its [name] under it.
 *
 * @param on lit, as what's on is everywhere.
 */
@Composable
internal fun NamedFace(icon: ImageVector, name: String, modifier: Modifier = Modifier, tint: Color = MaterialTheme.colorScheme.onSurface, on: Boolean = false, enabled: Boolean = true) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).padding(vertical = 4.dp).alpha(if (enabled) 1f else 0.38f),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(56.dp).background(if (on) VigilColors.Amber else MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape),
        ) {
            Icon(icon, contentDescription = null, tint = if (on) VigilColors.OnAmber else tint, modifier = Modifier.size(26.dp))
        }
        Text(name, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
    }
}

/** @param description what pressing it does, for a screen reader, which the [name] alone doesn't say. */
@Composable
internal fun NamedControl(icon: ImageVector, name: String, description: String, onClick: () -> Unit, tint: Color = MaterialTheme.colorScheme.onSurface, on: Boolean = false, enabled: Boolean = true) {
    NamedFace(
        icon,
        name,
        tint = tint,
        on = on,
        enabled = enabled,
        modifier = Modifier
            .focusHighlight(RoundedCornerShape(16.dp))
            .clip(RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .clearAndSetSemantics { contentDescription = description },
    )
}
