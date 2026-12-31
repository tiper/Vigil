package io.github.tiper.vigil.feature.motion

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxDefaults
import androidx.compose.material3.SwipeToDismissBoxState
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.cancel
import io.github.tiper.vigil.core.ui.resources.delete
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.motion.Happening
import io.github.tiper.vigil.domain.repository.MotionEventRepository
import io.github.tiper.vigil.feature.motion.resources.Res
import io.github.tiper.vigil.feature.motion.resources.clear
import io.github.tiper.vigil.feature.motion.resources.clear_body
import io.github.tiper.vigil.feature.motion.resources.clear_camera_title
import io.github.tiper.vigil.feature.motion.resources.clear_title
import io.github.tiper.vigil.feature.motion.resources.events_capacity
import io.github.tiper.vigil.feature.motion.resources.events_deleted
import io.github.tiper.vigil.feature.motion.resources.events_empty
import io.github.tiper.vigil.feature.motion.resources.events_empty_title
import io.github.tiper.vigil.feature.motion.resources.events_not_deleted
import io.github.tiper.vigil.feature.motion.resources.events_title
import io.github.tiper.vigil.feature.motion.resources.every_camera
import io.github.tiper.vigil.feature.motion.resources.today
import io.github.tiper.vigil.feature.motion.resources.undo
import io.github.tiper.vigil.feature.motion.resources.yesterday
import io.github.tiper.vigil.ui.components.BackTopBar
import io.github.tiper.vigil.ui.components.ChoiceMenuItem
import io.github.tiper.vigil.ui.components.ConfirmDialog
import io.github.tiper.vigil.ui.components.EmptyState
import io.github.tiper.vigil.ui.components.Hint
import io.github.tiper.vigil.ui.components.OptionsMenu
import io.github.tiper.vigil.ui.components.SCREEN_MARGIN
import io.github.tiper.vigil.ui.focus.focusHighlight
import io.github.tiper.vigil.ui.motion.EventThumbnail
import io.github.tiper.vigil.ui.motion.label
import io.github.tiper.vigil.ui.motion.times
import io.github.tiper.vigil.ui.time.formatDay
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/**
 * The motion log.
 *
 * @param camera whose events to start with; `null` for every camera's.
 * @param event the one to open, which closing then leaves the screen by.
 */
@OptIn(ExperimentalTime::class)
@Composable
fun MotionEventsScreen(
    onOpenCamera: (CameraId) -> Unit,
    /** Where the recordings have the event. */
    onOpenRecording: (MotionEvent) -> Unit,
    /** `null` where the log is one of the tabs. */
    onBack: (() -> Unit)?,
    camera: CameraId? = null,
    event: String? = null,
    /** Told whether an event has the screen to itself. */
    onEventOpen: (Boolean) -> Unit = {},
    viewModel: MotionEventsViewModel = metroViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val events = state.events
    val shown = state.shown
    // The ViewModel keeps the filters while the log is open. They're saved here too, for when the
    // app is closed underneath it.
    var savedCamera by rememberSaveable { mutableStateOf(camera?.value) }
    var savedKind by rememberSaveable { mutableStateOf<Detection?>(null) }
    LaunchedEffect(Unit) { viewModel.restoreFilters(EventFilters(savedCamera?.let(::CameraId), savedKind)) }
    // Anything that arrives with this on screen has been seen.
    LaunchedEffect(events) { if (events != null) viewModel.seen() }
    LaunchedEffect(state.filters, events == null) {
        if (events != null) {
            savedCamera = state.filters.camera?.value
            savedKind = state.filters.kind
        }
    }
    var openEvent by rememberSaveable { mutableStateOf(event) }
    var clearing by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    /** @param removed as the view model's remove gives it: `null` says none could go. */
    fun offerUndo(message: suspend () -> String, removed: List<MotionEvent>?) {
        if (removed?.isEmpty() == true) return
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            if (removed == null) {
                // As when their pictures can't be deleted: they stay, and say so.
                snackbar.showSnackbar(getString(Res.string.events_not_deleted))
                return@launch
            }
            var undone = false
            try {
                undone = snackbar.showSnackbar(message(), actionLabel = getString(Res.string.undo), duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed
            } finally {
                viewModel.settle(removed, undone)
            }
        }
    }
    val delete: (MotionEvent) -> Unit = { event ->
        scope.launch { offerUndo({ getPluralString(Res.plurals.events_deleted, 1, 1) }, viewModel.remove(event)) }
    }

    Scaffold(
        topBar = {
            BackTopBar(stringResource(Res.string.events_title), onBack) {
                if (!events.isNullOrEmpty()) {
                    TextButton(onClick = { clearing = true }) { Text(stringResource(Res.string.clear)) }
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.TopCenter) {
            when {
                events == null -> CircularProgressIndicator(Modifier.padding(32.dp))
                events.isEmpty() -> EmptyState(
                    icon = Icons.Default.Notifications,
                    title = stringResource(Res.string.events_empty_title),
                    body = stringResource(Res.string.events_empty),
                )
                else -> Column(Modifier.widthIn(max = 720.dp).fillMaxSize()) {
                    Filters(events, state.filters, viewModel::showCamera, viewModel::showKind)
                    LazyColumn(Modifier.fillMaxSize()) {
                        state.days.forEach { day ->
                            stickyHeader(key = day.date.toString()) { DayHeader(day) }
                            // By its first event, which stays the same as more happens.
                            items(day.happenings, key = { it.earliest.id }) { happening ->
                                HappeningRow(
                                    happening,
                                    viewModel,
                                    onClick = { openEvent = happening.latest.id },
                                    onDelete = { putBack ->
                                        scope.launch {
                                            val removed = viewModel.remove(happening)
                                            val count = removed?.size ?: 0
                                            // First: the row going back can be cut short, and what went must still be offered back.
                                            offerUndo({ getPluralString(Res.plurals.events_deleted, count, count) }, removed)
                                            if (count < happening.events.size) putBack()
                                        }
                                    },
                                )
                            }
                        }
                        if (events.size >= MotionEventRepository.CAPACITY) {
                            item(key = "capacity") {
                                Hint(stringResource(Res.string.events_capacity, MotionEventRepository.CAPACITY), Modifier.padding(SCREEN_MARGIN))
                            }
                        }
                    }
                }
            }
        }
    }
    if (clearing && shown.isNotEmpty()) {
        val camera = state.filters.camera?.let { chosen -> shown.first { it.cameraId == chosen }.cameraName }
        ConfirmDialog(
            title = when (camera) {
                null -> pluralStringResource(Res.plurals.clear_title, shown.size, shown.size)
                else -> pluralStringResource(Res.plurals.clear_camera_title, shown.size, shown.size, camera)
            },
            body = stringResource(Res.string.clear_body),
            confirm = stringResource(CoreRes.string.delete),
            dismiss = stringResource(CoreRes.string.cancel),
            onConfirm = {
                clearing = false
                scope.launch {
                    val removed = viewModel.clearShown()
                    val count = removed?.size ?: 0
                    offerUndo({ getPluralString(Res.plurals.events_deleted, count, count) }, removed)
                }
            },
            onDismiss = { clearing = false },
            destructive = true,
        )
    }
    val pages = shown
    val eventOpen = pages.any { it.id == openEvent }
    val tellEventOpen by rememberUpdatedState(onEventOpen)
    DisposableEffect(eventOpen) {
        tellEventOpen(eventOpen)
        onDispose { tellEventOpen(false) }
    }
    pages.indexOfFirst { it.id == openEvent }.takeIf { it >= 0 }?.let { first ->
        EventPager(
            viewModel = viewModel,
            events = pages,
            firstPage = first,
            snackbar = snackbar,
            onWatch = onOpenCamera,
            onRecording = onOpenRecording,
            onDelete = delete,
            // Only the event this opened with is the way out: any other was opened from the log.
            onClose = { if (event == null || openEvent != event) openEvent = null else onBack?.invoke() },
        )
    }
}

/** Which camera's events to show, and which kind, in one row. Neither is offered where there's only one. */
@Composable
private fun Filters(events: List<MotionEvent>, chosen: EventFilters, onCamera: (CameraId?) -> Unit, onKind: (Detection?) -> Unit) {
    // By name, as the latest to see something would keep changing places under the finger.
    val cameras = remember(events) { events.distinctBy { it.cameraId }.sortedBy { it.cameraName.lowercase() } }
    // Only those the chosen camera has: a tap on another would do nothing.
    val kinds = remember(events, chosen.camera) {
        events.filter { chosen.camera == null || it.cameraId == chosen.camera }.map { it.detection }.distinct().sorted()
    }
    if (cameras.size < 2 && kinds.size < 2) return
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = SCREEN_MARGIN),
    ) {
        if (cameras.size > 1) item { CameraFilter(cameras, chosen.camera, onCamera) }
        if (kinds.size > 1) {
            items(kinds) { kind ->
                FilterChip(chosen.kind == kind, onClick = { onKind(kind) }, label = { Text(kind.label()) })
            }
        }
    }
}

/** Says whose events these are, and opens the others. */
@Composable
private fun CameraFilter(cameras: List<MotionEvent>, chosen: CameraId?, onChoose: (CameraId?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(
            selected = chosen != null,
            onClick = { open = true },
            label = { Text(cameras.firstOrNull { it.cameraId == chosen }?.cameraName ?: stringResource(Res.string.every_camera)) },
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) },
        )
        OptionsMenu(expanded = open, onDismiss = { open = false }) {
            val option = @Composable { name: String, camera: CameraId? ->
                ChoiceMenuItem(name, selected = camera == chosen) { onChoose(camera) }
            }
            option(stringResource(Res.string.every_camera), null)
            cameras.forEach { option(it.cameraName, it.cameraId) }
        }
    }
}

@OptIn(ExperimentalTime::class)
@Composable
private fun DayHeader(day: EventDay) {
    Text(
        when (day.name) {
            DayName.Today -> stringResource(Res.string.today)
            DayName.Yesterday -> stringResource(Res.string.yesterday)
            DayName.Date -> formatDay(day.happenings.first().latest.at)
        },
        style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(16.dp, 8.dp).semantics { heading() },
    )
}

/** @param onDelete given what puts the row back, should some of the happening not go. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalTime::class)
@Composable
private fun HappeningRow(happening: Happening, viewModel: MotionEventsViewModel, onClick: () -> Unit, onDelete: (putBack: suspend () -> Unit) -> Unit) {
    val event = happening.latest
    // Not saved: a row that undo brings back would remember it was swiped away, and go again.
    val threshold = SwipeToDismissBoxDefaults.positionalThreshold
    val state = remember { SwipeToDismissBoxState(SwipeToDismissBoxValue.Settled, threshold) }
    val deleteLabel = stringResource(CoreRes.string.delete)
    val delete = { onDelete { state.reset() } }
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        onDismiss = { if (it == SwipeToDismissBoxValue.EndToStart) delete() },
        backgroundContent = {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.errorContainer).padding(horizontal = 24.dp),
                contentAlignment = Alignment.CenterEnd,
            ) {
                Icon(Icons.Default.Delete, contentDescription = null, tint = MaterialTheme.colorScheme.onErrorContainer)
            }
        },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.background)
                .focusHighlight()
                .clickable(onClick = onClick)
                .semantics {
                    customActions = listOf(CustomAccessibilityAction(deleteLabel) { delete(); true })
                }
                .padding(16.dp, 8.dp),
        ) {
            EventThumbnail(event, 112.dp, viewModel::picture)
            Column {
                Text(event.headline(), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(happening.times(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
