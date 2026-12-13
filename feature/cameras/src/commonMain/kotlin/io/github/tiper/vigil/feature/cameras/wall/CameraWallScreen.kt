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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.back
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.gridSource
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.model.stream
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.cycle_pages
import io.github.tiper.vigil.feature.cameras.resources.next_page
import io.github.tiper.vigil.feature.cameras.resources.page_indicator
import io.github.tiper.vigil.feature.cameras.resources.previous_page
import io.github.tiper.vigil.feature.cameras.resources.stop_cycling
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
import kotlin.math.ceil
import kotlin.math.sqrt
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** Edge-to-edge grid of live cameras, paged by the selected layout. */
@Composable
fun CameraWallScreen(
    onOpenCamera: (CameraId) -> Unit,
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
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                WallButton(Icons.AutoMirrored.Filled.ArrowBack, stringResource(CoreRes.string.back), onClick = onClose)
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
            ChromeFade(chrome.visible, Modifier.align(Alignment.CenterStart)) {
                WallButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, stringResource(Res.string.previous_page), Modifier.padding(16.dp)) { turnPage(-1) }
            }
            ChromeFade(chrome.visible, Modifier.align(Alignment.CenterEnd)) {
                WallButton(Icons.AutoMirrored.Filled.KeyboardArrowRight, stringResource(Res.string.next_page), Modifier.padding(16.dp)) { turnPage(1) }
            }
        }
        if (current.size > 1) {
            Label(
                stringResource(Res.string.page_indicator, pagerState.currentPage + 1, current.size),
                Modifier.align(Alignment.BottomCenter).padding(16.dp),
            )
        }
    }
}

@Composable
private fun WallButton(icon: ImageVector, description: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    IconButton(
        onClick = onClick,
        colors = IconButtonDefaults.iconButtonColors(containerColor = VigilColors.Scrim),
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
    // Wider than tall, unless the screen is the other way round.
    val across = ceil(sqrt(cameras.size.toDouble())).toInt().coerceAtLeast(1)
    val down = ceil(cameras.size.toDouble() / across).toInt()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val rows = cameras.chunked(if (maxHeight > maxWidth) down else across)
        val columns = rows.maxOf { it.size }
        Column(Modifier.fillMaxSize()) {
            rows.forEach { row ->
                Row(Modifier.weight(1f)) {
                    row.forEach { camera ->
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxSize()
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
                                // A camera with a smaller stream of its own is light enough to show
                                // whole; one without is shown whole while an Android device has room, and
                                // a keyframe at a time otherwise, so that a weak phone has decoding
                                // left for the other cameras.
                                smooth = camera.gridSource != null,
                            )
                            Spotlight(remember(camera.id) { viewModel.alerts(camera) }, Modifier.matchParentSize())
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
                    // Keep cells the same size on a partially filled last row.
                    repeat(columns - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** Outlines a camera for a moment when it alerts, to tell which of them the alert is about. */
@Composable
private fun Spotlight(alerts: Flow<MotionEvent>, modifier: Modifier = Modifier) {
    val lit by produceState(false, alerts) {
        alerts.collectLatest {
            value = true
            delay(SPOTLIGHT)
            value = false
        }
    }
    val color by animateColorAsState(if (lit) MaterialTheme.colorScheme.primary else Color.Transparent)
    Box(modifier.border(4.dp, color))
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
