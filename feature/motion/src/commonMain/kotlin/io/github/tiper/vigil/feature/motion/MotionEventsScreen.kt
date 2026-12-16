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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.all_cameras
import io.github.tiper.vigil.core.ui.resources.delete
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.feature.motion.resources.Res
import io.github.tiper.vigil.feature.motion.resources.clear
import io.github.tiper.vigil.feature.motion.resources.event_deleted
import io.github.tiper.vigil.feature.motion.resources.events_cleared
import io.github.tiper.vigil.feature.motion.resources.events_empty
import io.github.tiper.vigil.feature.motion.resources.events_empty_title
import io.github.tiper.vigil.feature.motion.resources.events_title
import io.github.tiper.vigil.feature.motion.resources.today
import io.github.tiper.vigil.feature.motion.resources.undo
import io.github.tiper.vigil.feature.motion.resources.yesterday
import io.github.tiper.vigil.ui.components.BackTopBar
import io.github.tiper.vigil.ui.components.EmptyState
import io.github.tiper.vigil.ui.feed.JpegImage
import io.github.tiper.vigil.ui.focus.focusHighlight
import io.github.tiper.vigil.ui.time.formatDay
import io.github.tiper.vigil.ui.time.formatTimeOfDay
import io.github.tiper.vigil.ui.time.uses24HourClock
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalTime::class)
@Composable
fun MotionEventsScreen(
    onOpenCamera: (CameraId) -> Unit,
    onBack: () -> Unit,
    viewModel: MotionEventsViewModel = metroViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val events = state.events
    val shown = state.shown
    // The ViewModel keeps the filters while the log is open. They're saved here too, for when the
    // app is closed underneath it.
    var savedCamera by rememberSaveable { mutableStateOf<String?>(null) }
    var savedKind by rememberSaveable { mutableStateOf<Detection?>(null) }
    LaunchedEffect(Unit) { viewModel.restoreFilters(EventFilters(savedCamera?.let(::CameraId), savedKind)) }
    LaunchedEffect(state.filters, events == null) {
        if (events != null) {
            savedCamera = state.filters.camera?.value
            savedKind = state.filters.kind
        }
    }
    var openEvent by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun offerUndo(message: suspend () -> String, removed: List<MotionEvent>) {
        if (removed.isEmpty()) return
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            var undone = false
            try {
                undone = snackbar.showSnackbar(message(), actionLabel = getString(Res.string.undo), duration = SnackbarDuration.Short) == SnackbarResult.ActionPerformed
            } finally {
                viewModel.settle(removed, undone)
            }
        }
    }
    val delete: (MotionEvent) -> Unit = { event ->
        scope.launch { offerUndo({ getString(Res.string.event_deleted) }, viewModel.remove(event)) }
    }

    Scaffold(
        topBar = {
            BackTopBar(stringResource(Res.string.events_title), onBack) {
                if (!events.isNullOrEmpty()) {
                    TextButton(onClick = { scope.launch { offerUndo({ getString(Res.string.events_cleared) }, viewModel.clearShown()) } }) { Text(stringResource(Res.string.clear)) }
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
                    CameraFilters(events, state.filters.camera, viewModel::showCamera)
                    KindFilters(events, state.filters.kind, viewModel::showKind)
                    LazyColumn(Modifier.fillMaxSize()) {
                        state.days.forEach { day ->
                            stickyHeader(key = day.date.toString()) { DayHeader(day) }
                            items(day.events, key = { it.id }) { event ->
                                EventRow(event, viewModel, onClick = { openEvent = event.id }, onDelete = { delete(event) })
                            }
                        }
                    }
                }
            }
        }
    }
    val pages = shown
    pages.indexOfFirst { it.id == openEvent }.takeIf { it >= 0 }?.let { first ->
        EventPager(
            viewModel = viewModel,
            events = pages,
            firstPage = first,
            snackbar = snackbar,
            onWatch = onOpenCamera,
            onDelete = delete,
            onClose = { openEvent = null },
        )
    }
}

/** Only worth showing once the log has more than one kind of event. */
@Composable
private fun KindFilters(events: List<MotionEvent>, selected: Detection?, onSelect: (Detection?) -> Unit) {
    val kinds = remember(events) { events.map { it.detection }.distinct().sorted() }
    if (kinds.size < 2) return
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
    ) {
        items(kinds) { kind ->
            FilterChip(selected == kind, onClick = { onSelect(kind) }, label = { Text(kind.label()) })
        }
    }
}

/** Only worth showing with more than one camera in the log. */
@Composable
private fun CameraFilters(events: List<MotionEvent>, selected: CameraId?, onSelect: (CameraId?) -> Unit) {
    val cameras = remember(events) { events.distinctBy { it.cameraId } }
    if (cameras.size < 2) return
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
    ) {
        item {
            FilterChip(selected == null, onClick = { onSelect(null) }, label = { Text(stringResource(CoreRes.string.all_cameras)) })
        }
        items(cameras, key = { it.cameraId.value }) { camera ->
            FilterChip(selected == camera.cameraId, onClick = { onSelect(camera.cameraId) }, label = { Text(camera.cameraName) })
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
            DayName.Date -> formatDay(day.events.first().at)
        },
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(16.dp, 8.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalTime::class)
@Composable
private fun EventRow(event: MotionEvent, viewModel: MotionEventsViewModel, onClick: () -> Unit, onDelete: () -> Unit) {
    val state = rememberSwipeToDismissBoxState()
    val deleteLabel = stringResource(CoreRes.string.delete)
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        onDismiss = { if (it == SwipeToDismissBoxValue.EndToStart) onDelete() },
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
                    customActions = listOf(CustomAccessibilityAction(deleteLabel) { onDelete(); true })
                }
                .padding(16.dp, 8.dp),
        ) {
            val jpeg by produceState<ByteArray?>(event.jpeg, event.id) { if (value == null) value = viewModel.picture(event) }
            JpegImage(
                jpeg = jpeg,
                contentDescription = null,
                orientation = event.orientation,
                modifier = Modifier.size(width = 128.dp, height = 72.dp).clip(RoundedCornerShape(8.dp)),
            )
            Column {
                Text(event.headline(), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(formatTimeOfDay(event.at, uses24HourClock()), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
