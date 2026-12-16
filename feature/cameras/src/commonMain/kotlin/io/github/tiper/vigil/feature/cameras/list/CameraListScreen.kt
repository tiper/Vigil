package io.github.tiper.vigil.feature.cameras.list

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.Dp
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
import io.github.tiper.vigil.feature.cameras.resources.cameras
import io.github.tiper.vigil.feature.cameras.resources.copy_from_device
import io.github.tiper.vigil.feature.cameras.resources.fullscreen
import io.github.tiper.vigil.feature.cameras.resources.layout
import io.github.tiper.vigil.feature.cameras.resources.no_cameras_body
import io.github.tiper.vigil.feature.cameras.resources.no_cameras_title
import io.github.tiper.vigil.ui.components.BackTopBar
import io.github.tiper.vigil.ui.components.ChoiceMenuItem
import io.github.tiper.vigil.ui.components.EmptyState
import io.github.tiper.vigil.ui.components.MainButton
import io.github.tiper.vigil.ui.components.OptionsMenu
import io.github.tiper.vigil.ui.components.SCREEN_MARGIN
import io.github.tiper.vigil.ui.focus.focusHighlight
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.notifications.rememberNotificationAccess
import io.github.tiper.vigil.ui.platform.canSync
import io.github.tiper.vigil.ui.theme.VigilColors
import org.jetbrains.compose.resources.stringResource

@Composable
fun CameraListScreen(
    onAddCamera: () -> Unit,
    onEditCamera: (CameraId) -> Unit,
    onOpenCamera: (CameraId) -> Unit,
    onOpenWall: () -> Unit,
    onOpenSync: () -> Unit,
    viewModel: CameraListViewModel = metroViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var pendingDelete by remember { mutableStateOf<Camera?>(null) }
    val loaded = state as? CameraListUiState.Loaded

    Scaffold(
        topBar = {
            BackTopBar(stringResource(Res.string.cameras), onBack = null) {
                // The empty screen has its own, bigger way to add one.
                if (loaded == null || loaded.cameras.isEmpty()) return@BackTopBar
                if (loaded.cameras.size > 1) {
                    LayoutMenu(loaded.layout, viewModel::setLayout)
                    IconButton(onClick = onOpenWall) {
                        Icon(VigilIcons.Fullscreen, contentDescription = stringResource(Res.string.fullscreen))
                    }
                }
                IconButton(onClick = onAddCamera) {
                    Icon(Icons.Default.Add, contentDescription = stringResource(Res.string.add_camera))
                }
            }
        },
    ) { padding ->
        // Pictures run on under the system's bar at the bottom, and scroll clear of it.
        val direction = LocalLayoutDirection.current
        val bottom = padding.calculateBottomPadding()
        Column(
            Modifier.fillMaxSize().padding(
                start = padding.calculateStartPadding(direction),
                top = padding.calculateTopPadding(),
                end = padding.calculateEndPadding(direction),
            ),
        ) {
            if (loaded != null && loaded.groups.isNotEmpty()) {
                GroupTabs(loaded.groups, loaded.selectedGroup, viewModel::selectGroup)
            }
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when {
                    loaded == null -> CircularProgressIndicator()
                    loaded.cameras.isEmpty() -> NoCameras(onAddCamera, onOpenSync)
                    else -> CameraGrid(loaded, viewModel, bottom, onOpenCamera, onEditCamera, onDelete = { pendingDelete = it })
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
    /** How much of the bottom is under the system's bar. */
    covered: Dp,
    onOpenCamera: (CameraId) -> Unit,
    onEditCamera: (CameraId) -> Unit,
    onDelete: (Camera) -> Unit,
) {
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    var menuFor by remember { mutableStateOf<String?>(null) }
    val reorder = remember(grid, scope, haptics, density) {
        GridReorder(
            grid = grid,
            scope = scope,
            edge = with(density) { 72.dp.toPx() },
            fastest = with(density) { 12.dp.toPx() },
            padding = with(density) { GRID_PADDING.toPx() }.let { Offset(it, it / 2) },
            slop = with(density) { 12.dp.toPx() },
            onLift = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
            onSwap = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
            onHeld = { menuFor = it },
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

    val window = LocalWindowInfo.current.containerDpSize
    val fontScale = LocalDensity.current.fontScale
    val plan = remember(state.layout, window, fontScale) { gridPlan(state.layout, window, fontScale) }
    LazyVerticalGrid(
        state = grid,
        columns = plan.cells,
        contentPadding = PaddingValues(start = GRID_PADDING, top = GRID_PADDING / 2, end = GRID_PADDING, bottom = GRID_PADDING + covered),
        horizontalArrangement = Arrangement.spacedBy(GRID_GAP),
        verticalArrangement = Arrangement.spacedBy(GRID_GAP),
        modifier = Modifier.fillMaxSize().reorderable(reorder, tiles, place),
    ) {
        itemsIndexed(
            cameras,
            key = { _, camera -> camera.id.value },
            span = { index, _ -> GridItemSpan(if (plan.isWide(index, cameras.size)) maxLineSpan else 1) },
        ) { index, camera ->
            val carried = reorder.carried == camera.id.value
            CameraTile(
                camera = camera,
                // By stream: a new name or group is no reason to reconnect.
                feed = remember(camera.stream, camera.preview) { viewModel.feed(camera) },
                stats = remember(camera.stream, camera.preview) { viewModel.stats(camera) },
                lastSeen = state.lastSeen[camera.id],
                lifted = carried,
                canMoveEarlier = index > 0,
                canMoveLater = index < cameras.lastIndex,
                menuOpen = menuFor == camera.id.value,
                onMenu = { menuFor = camera.id.value.takeIf { _ -> it } },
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

private val GRID_PADDING = SCREEN_MARGIN
private val GRID_GAP = 10.dp

@Composable
private fun LayoutMenu(current: GridLayout, onLayoutChange: (GridLayout) -> Unit) {
    Box {
        var open by remember { mutableStateOf(false) }
        IconButton(onClick = { open = true }) {
            Icon(VigilIcons.GridView, contentDescription = stringResource(Res.string.layout))
        }
        OptionsMenu(expanded = open, onDismiss = { open = false }) {
            // Four columns on a phone would leave nothing to see.
            val width = LocalWindowInfo.current.containerDpSize.width
            GridLayout.entries.filter { it == current || MIN_COLUMN_WIDTH * (it.columns ?: 0) <= width }.forEach { layout ->
                ChoiceMenuItem(stringResource(layout.label), selected = layout == current) { onLayoutChange(layout) }
            }
        }
    }
}

private val MIN_COLUMN_WIDTH = 160.dp

@Composable
private fun GroupTabs(groups: List<String>, selected: String?, onSelected: (String?) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = SCREEN_MARGIN - GROUP_PADDING).selectableGroup(),
    ) {
        GroupTab(stringResource(CoreRes.string.all_cameras), selected == null) { onSelected(null) }
        groups.forEach { group -> GroupTab(group, selected == group) { onSelected(group) } }
    }
}

@Composable
private fun GroupTab(name: String, selected: Boolean, onClick: () -> Unit) {
    val color by animateColorAsState(if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant)
    val line by animateColorAsState(if (selected) VigilColors.Amber else Color.Transparent)
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .focusHighlight(RoundedCornerShape(10.dp))
            .selectable(selected, role = Role.Tab, onClick = onClick)
            .heightIn(min = 48.dp)
            .padding(horizontal = GROUP_PADDING),
    ) {
        Text(name, color = color, style = MaterialTheme.typography.titleMedium, maxLines = 1)
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.padding(bottom = 6.dp).fillMaxWidth().height(3.dp).background(line, CircleShape))
        }
    }
}

private val GROUP_PADDING = 12.dp

@Composable
private fun NoCameras(onAddCamera: () -> Unit, onOpenSync: () -> Unit) {
    EmptyState(
        icon = VigilIcons.Videocam,
        title = stringResource(Res.string.no_cameras_title),
        body = stringResource(Res.string.no_cameras_body),
    ) {
        MainButton(onClick = onAddCamera) { Text(stringResource(Res.string.add_camera)) }
        // Typing camera addresses on a TV remote is slow; another device can send them over.
        if (canSync) OutlinedButton(onClick = onOpenSync) { Text(stringResource(Res.string.copy_from_device)) }
    }
}
