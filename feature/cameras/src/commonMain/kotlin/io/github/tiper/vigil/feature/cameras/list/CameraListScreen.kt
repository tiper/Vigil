package io.github.tiper.vigil.feature.cameras.list

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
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
import io.github.tiper.vigil.feature.cameras.rememberChangeFailures
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.add_camera
import io.github.tiper.vigil.feature.cameras.resources.cameras
import io.github.tiper.vigil.feature.cameras.resources.cameras_out_of_reach
import io.github.tiper.vigil.feature.cameras.resources.copy_from_device
import io.github.tiper.vigil.feature.cameras.resources.fullscreen
import io.github.tiper.vigil.feature.cameras.resources.layout
import io.github.tiper.vigil.feature.cameras.resources.move_earlier
import io.github.tiper.vigil.feature.cameras.resources.move_later
import io.github.tiper.vigil.feature.cameras.resources.no_cameras_body
import io.github.tiper.vigil.feature.cameras.resources.no_cameras_title
import io.github.tiper.vigil.ui.components.BackTopBar
import io.github.tiper.vigil.ui.components.ChoiceMenuItem
import io.github.tiper.vigil.ui.components.EmptyState
import io.github.tiper.vigil.ui.components.MainButton
import io.github.tiper.vigil.ui.components.MenuItem
import io.github.tiper.vigil.ui.components.OptionsMenu
import io.github.tiper.vigil.ui.components.SCREEN_MARGIN
import io.github.tiper.vigil.ui.focus.focusHighlight
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.notifications.rememberNotificationAccess
import io.github.tiper.vigil.ui.platform.canSync
import io.github.tiper.vigil.ui.theme.VigilColors
import io.github.tiper.vigil.ui.window.aboveBanner
import io.github.tiper.vigil.ui.window.clearOfBanner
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
    val outOfReach by viewModel.networksOutOfReach.collectAsStateWithLifecycle()
    var pendingDelete by remember { mutableStateOf<Camera?>(null) }
    val loaded = state as? CameraListUiState.Loaded

    val snackbar = rememberChangeFailures(viewModel.failures)
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar, Modifier.clearOfBanner()) },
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
        // Over the pictures rather than above them: a camera pushed off the screen no longer counts, and could take the line with it.
        bottomBar = { if (outOfReach.isNotEmpty()) OutOfReach(outOfReach) },
    ) { padding ->
        // Pictures run on under what's at the bottom, and scroll clear of it.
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
                GroupTabs(loaded.groups, loaded.selectedGroup, viewModel::selectGroup, viewModel::placeGroup)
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
    /** How much of the bottom is under something else. */
    covered: Dp,
    onOpenCamera: (CameraId) -> Unit,
    onEditCamera: (CameraId) -> Unit,
    onDelete: (Camera) -> Unit,
) {
    val grid = rememberLazyGridState()
    var menuFor by remember { mutableStateOf<String?>(null) }
    val notifications = rememberNotificationAccess()
    val reorder = rememberGridReorder(
        grid = grid,
        padding = DpOffset(GRID_PADDING, GRID_PADDING / 2),
        tiles = remember(state.cameras) { state.cameras.map { it.id.value } },
        place = { id, index, onNotSaved -> viewModel.place(CameraId(id), index, onNotSaved) },
        onHeld = { menuFor = it },
    )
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
        modifier = Modifier.fillMaxSize().reorderable(reorder),
    ) {
        itemsIndexed(
            cameras,
            key = { _, camera -> camera.id.value },
            span = { index, _ -> GridItemSpan(if (plan.isWide(index, cameras.size)) maxLineSpan else 1) },
        ) { index, camera ->
            CameraTile(
                camera = camera,
                // By stream: a new name or group is no reason to reconnect.
                feed = remember(camera.stream, camera.preview) { viewModel.feed(camera) },
                stats = remember(camera.stream, camera.preview) { viewModel.stats(camera) },
                lastSeen = state.lastSeen[camera.id],
                lifted = reorder.carried == camera.id.value,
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
                modifier = carriedBy(reorder, camera.id.value),
            )
        }
    }
}

private val GRID_PADDING = SCREEN_MARGIN
private val GRID_GAP = 10.dp

/** Says that the device is away from the cameras' [networks], and what to do about it. */
@Composable
internal fun OutOfReach(networks: List<String>) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
    ) {
        Surface(
            color = MaterialTheme.colorScheme.secondaryContainer,
            shape = MaterialTheme.shapes.medium,
            modifier = Modifier
                .aboveBanner()
                .widthIn(max = 600.dp)
                .padding(horizontal = SCREEN_MARGIN, vertical = 12.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Text(
                stringResource(Res.string.cameras_out_of_reach, networks.joinToString()),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            )
        }
    }
}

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

/** Held and let go, or asked for with keys, a group has a menu that moves it; dragged, it's put in place. "All" stays first. */
@Composable
private fun GroupTabs(groups: List<String>, selected: String?, onSelected: (String?) -> Unit, onPlace: (String, Int, onNotSaved: () -> Unit) -> Unit) {
    val row = rememberLazyGridState()
    var menuFor by remember { mutableStateOf<String?>(null) }
    val reorder = rememberGridReorder(
        grid = row,
        padding = DpOffset(TABS_PADDING, 0.dp),
        // One alone has nowhere to go.
        tiles = if (groups.size > 1) groups else emptyList(),
        place = onPlace,
        onHeld = { menuFor = it },
    )
    val shown = reorder.order ?: groups

    LazyHorizontalGrid(
        rows = GridCells.Fixed(1),
        state = row,
        contentPadding = PaddingValues(horizontal = TABS_PADDING),
        modifier = Modifier.fillMaxWidth().height(tabHeight()).reorderable(reorder).selectableGroup(),
    ) {
        item(key = ALL_CAMERAS) { GroupTab(stringResource(CoreRes.string.all_cameras), selected == null, onClick = { onSelected(null) }) }
        itemsIndexed(shown, key = { _, group -> group }) { index, group ->
            GroupTab(
                name = group,
                selected = selected == group,
                onClick = { onSelected(group) },
                modifier = carriedBy(reorder, group),
                lifted = reorder.carried == group,
                onEarlier = if (index > 0) ({ onPlace(group, index - 1) {} }) else null,
                onLater = if (index < shown.lastIndex) ({ onPlace(group, index + 1) {} }) else null,
                menuOpen = menuFor == group,
                onMenu = { menuFor = group.takeIf { _ -> it } },
            )
        }
    }
}

/** @param onEarlier moves it one place earlier; `null` where it can't go. [onLater] likewise. With neither it has no menu. */
@Composable
private fun GroupTab(
    name: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    lifted: Boolean = false,
    onEarlier: (() -> Unit)? = null,
    onLater: (() -> Unit)? = null,
    menuOpen: Boolean = false,
    onMenu: (open: Boolean) -> Unit = {},
) {
    val color by animateColorAsState(if (selected) MaterialTheme.colorScheme.onBackground else MaterialTheme.colorScheme.onSurfaceVariant)
    val line by animateColorAsState(if (selected) VigilColors.Amber else Color.Transparent)
    val background by animateColorAsState(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = if (lifted) 1f else 0f))
    val earlier = stringResource(Res.string.move_earlier)
    val later = stringResource(Res.string.move_later)
    val hasMenu = onEarlier != null || onLater != null
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(background)
            .focusHighlight(RoundedCornerShape(10.dp))
            .then(if (hasMenu) Modifier.opensMenu { onMenu(true) } else Modifier)
            .selectableTab(selected, onHeld = { if (hasMenu) onMenu(true) else onClick() }, onClick = onClick)
            .semantics {
                customActions = listOfNotNull(
                    onEarlier?.let { CustomAccessibilityAction(earlier) { it(); true } },
                    onLater?.let { CustomAccessibilityAction(later) { it(); true } },
                )
            }
            .fillMaxHeight()
            .padding(horizontal = GROUP_PADDING),
    ) {
        Text(name, color = color, style = MaterialTheme.typography.titleMedium, maxLines = 1)
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.BottomCenter) {
            Box(Modifier.padding(bottom = 6.dp).fillMaxWidth().height(3.dp).background(line, CircleShape))
        }
        OptionsMenu(expanded = menuOpen, onDismiss = { onMenu(false) }) {
            MenuItem(earlier, Icons.AutoMirrored.Filled.KeyboardArrowLeft, enabled = onEarlier != null, onClick = { onEarlier?.invoke() })
            MenuItem(later, Icons.AutoMirrored.Filled.KeyboardArrowRight, enabled = onLater != null, onClick = { onLater?.invoke() })
        }
    }
}

/** Room for the name at any text size, with the line under it, and never less than a finger needs. */
@Composable
private fun tabHeight(): Dp = with(LocalDensity.current) { MaterialTheme.typography.titleMedium.lineHeight.toDp() + 24.dp }.coerceAtLeast(48.dp)

/** A group's name is never empty. */
private const val ALL_CAMERAS = ""
private val GROUP_PADDING = 12.dp
private val TABS_PADDING = SCREEN_MARGIN - GROUP_PADDING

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
