package io.github.tiper.vigil.feature.cameras.wall

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.back
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.model.stream
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.cycle_pages
import io.github.tiper.vigil.feature.cameras.resources.next_page
import io.github.tiper.vigil.feature.cameras.resources.page_indicator
import io.github.tiper.vigil.feature.cameras.resources.previous_page
import io.github.tiper.vigil.feature.cameras.resources.stop_cycling
import io.github.tiper.vigil.feature.cameras.resources.wall_alert
import io.github.tiper.vigil.ui.chrome.ChromeFade
import io.github.tiper.vigil.ui.chrome.chromeActivity
import io.github.tiper.vigil.ui.chrome.rememberChromeState
import io.github.tiper.vigil.ui.feed.CameraFeedView
import io.github.tiper.vigil.ui.feed.StreamStatsLabel
import io.github.tiper.vigil.ui.focus.focusHighlight
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.input.LastInput
import io.github.tiper.vigil.ui.input.lastInput
import io.github.tiper.vigil.ui.theme.VigilColors
import io.github.tiper.vigil.ui.window.ImmersiveMode
import io.github.tiper.vigil.ui.window.KeepScreenOn
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Edge-to-edge grid of live cameras, paged by the selected layout.
 *
 * @param onShowing told which cameras are on the page in view.
 */
@Composable
fun CameraWallScreen(
    onOpenCamera: (CameraId) -> Unit,
    onShowing: (Set<CameraId>) -> Unit,
    onClose: () -> Unit,
    viewModel: CameraWallViewModel = metroViewModel(),
) {
    val pages by viewModel.pages.collectAsStateWithLifecycle()
    LaunchedEffect(pages) {
        if (pages?.isEmpty() == true) onClose()
    }
    ImmersiveMode()
    KeepScreenOn()

    val current = pages.orEmpty()
    val pagerState = rememberPagerState { current.size }
    val inView = current.getOrNull(pagerState.currentPage)
    LaunchedEffect(inView) { onShowing(inView.orEmpty().mapTo(mutableSetOf()) { it.id }) }
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val chrome = rememberChromeState()
    // A remote's OK opens the camera it's on: back here, it should still be there.
    var lastOpened by rememberSaveable { mutableStateOf<String?>(null) }
    fun turnPage(delta: Int): Boolean {
        // targetPage, not currentPage, so presses during the animation keep counting.
        val target = (pagerState.targetPage + delta).coerceIn(0, (current.size - 1).coerceAtLeast(0))
        if (target == pagerState.targetPage) return false
        scope.launch { pagerState.animateScrollToPage(target) }
        return true
    }

    var cycling by rememberSaveable { mutableStateOf(false) }
    // From the page it settled on, so turning a page by hand gets that page its full time.
    LaunchedEffect(cycling, pagerState.settledPage, current.size) {
        if (!cycling || current.size < 2) return@LaunchedEffect
        delay(CYCLE)
        val next = (pagerState.settledPage + 1) % current.size
        // Straight back to the start, not through every camera on the way.
        if (next == 0) pagerState.scrollToPage(0) else pagerState.animateScrollToPage(next)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .chromeActivity(chrome, touchShows = true)
            // Remotes: the D-pad moves between cameras and turns the page at the edge; paging and
            // channel keys always turn it.
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.PageDown, Key.ChannelUp, Key.MediaNext -> turnPage(1)
                    Key.PageUp, Key.ChannelDown, Key.MediaPrevious -> turnPage(-1)
                    Key.DirectionRight -> focusManager.moveFocus(FocusDirection.Right) || turnPage(1)
                    Key.DirectionLeft -> focusManager.moveFocus(FocusDirection.Left) || turnPage(-1)
                    else -> false
                }
            },
    ) {
        // Only the visible page is composed, so only its cameras stream.
        HorizontalPager(state = pagerState, key = { current[it].first().id.value }) { page ->
            WallPage(
                cameras = current[page],
                viewModel = viewModel,
                onOpenCamera = {
                    lastOpened = it.value
                    onOpenCamera(it)
                },
                focusFirst = page == pagerState.settledPage,
                lastOpened = lastOpened,
            )
        }
        ChromeFade(chrome.visible) {
            Row(Modifier.safeDrawingPadding().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WallButton(VigilIcons.Back, stringResource(CoreRes.string.back), onClick = onClose)
                if (current.size > 1) {
                    WallButton(
                        if (cycling) VigilIcons.Pause else Icons.Default.PlayArrow,
                        stringResource(if (cycling) Res.string.stop_cycling else Res.string.cycle_pages),
                    ) { cycling = !cycling }
                }
            }
        }
        // Mice can't swipe; a finger or a remote doesn't need these.
        if (current.size > 1 && lastInput != LastInput.Touch) {
            ChromeFade(chrome.visible, Modifier.align(Alignment.CenterStart).safeDrawingPadding()) {
                WallButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(Res.string.previous_page), Modifier.padding(16.dp)) { turnPage(-1) }
            }
            ChromeFade(chrome.visible, Modifier.align(Alignment.CenterEnd).safeDrawingPadding()) {
                WallButton(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(Res.string.next_page), Modifier.padding(16.dp)) { turnPage(1) }
            }
        }
        if (current.size > 1) {
            Label(
                stringResource(Res.string.page_indicator, pagerState.currentPage + 1, current.size),
                Modifier.align(Alignment.BottomCenter).safeDrawingPadding().padding(16.dp),
            )
        }
    }
}

@Composable
private fun WallButton(icon: ImageVector, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        colors = IconButtonDefaults.iconButtonColors(containerColor = VigilColors.Control),
        modifier = modifier.focusHighlight(),
    ) {
        Icon(icon, contentDescription = description, tint = Color.White)
    }
}

@Composable
private fun WallPage(
    cameras: List<Camera>,
    viewModel: CameraWallViewModel,
    onOpenCamera: (CameraId) -> Unit,
    focusFirst: Boolean,
    lastOpened: String?,
) {
    // Land on a camera of each page so a remote can start moving straight away.
    val firstCell = remember { FocusRequester() }
    val landing = cameras.firstOrNull { it.id.value == lastOpened } ?: cameras.first()
    LaunchedEffect(focusFirst) {
        if (focusFirst) runCatching { firstCell.requestFocus() }
    }
    // Clear of the camera cut into the screen, which would hide part of one of these.
    BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout), contentAlignment = Alignment.Center) {
        val grid = wallGrid(cameras.size, maxWidth.value, maxHeight.value)
        // Each placed by itself rather than in rows, so that one is still the same camera, with its
        // picture and its alert, once the screen is turned and it moves to another row.
        Box(Modifier.size((grid.cellWidth * grid.columns).dp, (grid.cellHeight * grid.rows).dp)) {
            cameras.forEachIndexed { index, camera ->
                val row = index / grid.columns
                val column = index % grid.columns
                val inRow = minOf(grid.columns, cameras.size - row * grid.columns)
                key(camera.id) {
                    Box(
                        Modifier
                            .offset((grid.cellWidth * (column + (grid.columns - inRow) / 2f)).dp, (grid.cellHeight * row).dp)
                            .size(grid.cellWidth.dp, grid.cellHeight.dp)
                            .then(if (camera == landing) Modifier.focusRequester(firstCell) else Modifier)
                            .focusHighlight()
                            .clickable { onOpenCamera(camera.id) },
                    ) {
                        CameraFeedView(
                            // By stream: a new name or group is no reason to reconnect.
                            feed = remember(camera.stream, camera.preview) { viewModel.feed(camera) },
                            contentDescription = camera.name,
                            modifier = Modifier.fillMaxSize(),
                            orientation = camera.orientation,
                            pictureKey = camera.id.value,
                            // So that a weak phone has decoding left for the other cameras.
                            smooth = false,
                        )
                        Spotlight(camera.name, remember(camera.id) { viewModel.alerts(camera) }, Modifier.matchParentSize())
                        // The stats sit bottom left as everywhere else, above the camera's name.
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp),
                        ) {
                            StreamStatsLabel(remember(camera.stream, camera.preview) { viewModel.stats(camera) })
                            Label(camera.name)
                        }
                    }
                }
            }
        }
    }
}

/** Outlines a camera for a moment when it alerts, to tell which of them the alert is about, and says so to a screen reader. */
@Composable
private fun Spotlight(cameraName: String, alerts: Flow<MotionEvent>, modifier: Modifier = Modifier) {
    val lit by produceState(false, alerts) {
        alerts.collectLatest {
            value = true
            delay(SPOTLIGHT)
            value = false
        }
    }
    val color by animateColorAsState(if (lit) VigilColors.Amber else Color.Transparent)
    val words = stringResource(Res.string.wall_alert, cameraName)
    Box(
        modifier
            .border(4.dp, color)
            .semantics {
                liveRegion = LiveRegionMode.Polite
                if (lit) contentDescription = words
            },
    )
}

private val SPOTLIGHT = 10.seconds
private val CYCLE = 15.seconds

@Composable
private fun Label(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        color = Color.White,
        style = MaterialTheme.typography.labelMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .background(VigilColors.Scrim, RoundedCornerShape(4.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
