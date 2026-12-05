package io.github.tiper.vigil.feature.cameras.list

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.all_cameras
import io.github.tiper.vigil.core.ui.resources.delete
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.GridLayout
import io.github.tiper.vigil.domain.model.stream
import io.github.tiper.vigil.feature.cameras.DeleteCameraDialog
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.add_camera
import io.github.tiper.vigil.feature.cameras.resources.copy_from_device
import io.github.tiper.vigil.feature.cameras.resources.fullscreen
import io.github.tiper.vigil.feature.cameras.resources.layout
import io.github.tiper.vigil.feature.cameras.resources.motion_events
import io.github.tiper.vigil.feature.cameras.resources.motion_events_new
import io.github.tiper.vigil.feature.cameras.resources.no_cameras_body
import io.github.tiper.vigil.feature.cameras.resources.no_cameras_title
import io.github.tiper.vigil.feature.cameras.resources.settings
import io.github.tiper.vigil.ui.components.EmptyState
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.notifications.rememberNotificationAccess
import io.github.tiper.vigil.ui.platform.canSync
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraListScreen(
    onAddCamera: () -> Unit,
    onEditCamera: (CameraId) -> Unit,
    onOpenCamera: (CameraId) -> Unit,
    onOpenWall: () -> Unit,
    onOpenEvents: () -> Unit,
    onOpenSync: () -> Unit,
    onOpenSettings: () -> Unit,
    viewModel: CameraListViewModel = metroViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val unseenEvents by viewModel.unseenEvents.collectAsStateWithLifecycle()
    var pendingDelete by remember { mutableStateOf<Camera?>(null) }
    val loaded = state as? CameraListUiState.Loaded

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Vigil") },
                actions = {
                    if (loaded != null) {
                        IconButton(onClick = onOpenEvents) {
                            BadgedBox(badge = { if (unseenEvents > 0) Badge { Text(if (unseenEvents > 99) "99+" else "$unseenEvents") } }) {
                                Icon(
                                    Icons.Default.Notifications,
                                    contentDescription = when (unseenEvents) {
                                        0 -> stringResource(Res.string.motion_events)
                                        else -> pluralStringResource(Res.plurals.motion_events_new, unseenEvents, unseenEvents)
                                    },
                                )
                            }
                        }
                        if (loaded.cameras.size > 1) {
                            LayoutMenu(loaded.layout, viewModel::setLayout)
                            IconButton(onClick = onOpenWall) {
                                Icon(VigilIcons.Fullscreen, contentDescription = stringResource(Res.string.fullscreen))
                            }
                        }
                    }
                    IconButton(onClick = onOpenSettings) {
                        Icon(Icons.Default.Settings, contentDescription = stringResource(Res.string.settings))
                    }
                },
            )
        },
        floatingActionButton = {
            // The empty screen has its own, bigger way to add one.
            if (loaded?.cameras?.isNotEmpty() == true) {
                FloatingActionButton(onClick = onAddCamera) {
                    Icon(Icons.Default.Add, contentDescription = stringResource(Res.string.add_camera))
                }
            }
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (loaded != null && loaded.groups.isNotEmpty()) {
                GroupChips(loaded.groups, loaded.selectedGroup, viewModel::selectGroup)
            }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when {
                    loaded == null -> CircularProgressIndicator()
                    loaded.cameras.isEmpty() -> NoCameras(onAddCamera, onOpenSync)
                    else -> CameraGrid(loaded, viewModel, onOpenCamera, onEditCamera, onDelete = { pendingDelete = it })
                }
            }
        }
    }

    pendingDelete?.let { camera ->
        DeleteCameraDialog(
            camera.name,
            onConfirm = {
                viewModel.delete(camera.id)
                pendingDelete = null
            },
            onDismiss = { pendingDelete = null },
        )
    }
}

@Composable
private fun CameraGrid(
    state: CameraListUiState.Loaded,
    viewModel: CameraListViewModel,
    onOpenCamera: (CameraId) -> Unit,
    onEditCamera: (CameraId) -> Unit,
    onDelete: (Camera) -> Unit,
) {
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val reorder = remember(grid, scope, haptics, density) {
        GridReorder(
            grid = grid,
            scope = scope,
            edge = with(density) { 72.dp.toPx() },
            fastest = with(density) { 12.dp.toPx() },
            padding = with(density) { GRID_PADDING.toPx() }.let { Offset(it, it) },
            onLift = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
            onSwap = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
        )
    }
    val notifications = rememberNotificationAccess()
    val tiles = rememberUpdatedState(remember(state.cameras) { state.cameras.map { it.id.value } })
    val place = rememberUpdatedState<(String, Int) -> Unit> { id, index -> viewModel.place(CameraId(id), index) }
    LaunchedEffect(tiles.value) { reorder.settled() }
    LaunchedEffect(reorder.holding) { reorder.follow() }
    val cameras = remember(state.cameras, reorder.order) {
        reorder.order?.let { order -> state.cameras.associateBy { it.id.value }.let { byId -> order.mapNotNull(byId::get) } } ?: state.cameras
    }

    LazyVerticalGrid(
        state = grid,
        columns = state.layout.columns?.let(GridCells::Fixed) ?: GridCells.Adaptive(minSize = 320.dp),
        // Extra bottom space so the FAB never covers the last row.
        contentPadding = PaddingValues(start = GRID_PADDING, top = GRID_PADDING, end = GRID_PADDING, bottom = 88.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.fillMaxSize().reorderable(reorder, tiles, place),
    ) {
        itemsIndexed(cameras, key = { _, camera -> camera.id.value }) { index, camera ->
            val carried = reorder.carried == camera.id.value
            CameraTile(
                camera = camera,
                // By stream: a new name or group is no reason to reconnect.
                feed = remember(camera.stream, camera.preview) { viewModel.feed(camera) },
                stats = remember(camera.stream, camera.preview) { viewModel.stats(camera) },
                lifted = carried,
                canMoveEarlier = index > 0,
                canMoveLater = index < cameras.lastIndex,
                onOpen = { onOpenCamera(camera.id) },
                onEdit = { onEditCamera(camera.id) },
                onMove = { viewModel.move(camera.id, it) },
                onDelete = { onDelete(camera) },
                soundAlerts = state.soundAlerts[camera.id],
                onSoundAlerts = { on ->
                    if (on) notifications.request()
                    viewModel.setSoundAlerts(camera, on)
                },
                modifier = if (carried) {
                    // An offset, since video views on iOS don't follow graphics layers.
                    Modifier.zIndex(1f).offset { reorder.offset }.animateItem(placementSpec = null)
                } else {
                    Modifier.animateItem()
                },
            )
        }
    }
}

private val GRID_PADDING = 12.dp

@Composable
private fun LayoutMenu(current: GridLayout, onLayoutChange: (GridLayout) -> Unit) {
    Box {
        var open by remember { mutableStateOf(false) }
        IconButton(onClick = { open = true }) {
            Icon(VigilIcons.GridView, contentDescription = stringResource(Res.string.layout))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            // Four columns on a phone would leave nothing to see.
            val width = LocalWindowInfo.current.containerSize.width / LocalDensity.current.density
            GridLayout.entries.filter { it == current || (it.columns ?: 0) * MIN_COLUMN_WIDTH <= width }.forEach { layout ->
                DropdownMenuItem(
                    text = { Text(stringResource(layout.label)) },
                    leadingIcon = { if (layout == current) Icon(Icons.Default.Check, contentDescription = null) },
                    onClick = {
                        open = false
                        onLayoutChange(layout)
                    },
                )
            }
        }
    }
}

private const val MIN_COLUMN_WIDTH = 160

@Composable
private fun GroupChips(groups: List<String>, selected: String?, onSelected: (String?) -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
    ) {
        FilterChip(
            selected = selected == null,
            onClick = { onSelected(null) },
            label = { Text(stringResource(CoreRes.string.all_cameras)) },
        )
        groups.forEach { group ->
            FilterChip(selected = selected == group, onClick = { onSelected(group) }, label = { Text(group) })
        }
    }
}

@Composable
private fun NoCameras(onAddCamera: () -> Unit, onOpenSync: () -> Unit) {
    EmptyState(
        icon = VigilIcons.Videocam,
        title = stringResource(Res.string.no_cameras_title),
        body = stringResource(Res.string.no_cameras_body),
    ) {
        Button(onClick = onAddCamera) { Text(stringResource(Res.string.add_camera)) }
        // Typing camera addresses on a TV remote is slow; another device can send them over.
        if (canSync) OutlinedButton(onClick = onOpenSync) { Text(stringResource(Res.string.copy_from_device)) }
    }
}
