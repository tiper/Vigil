package io.github.tiper.vigil.feature.motion

import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.back
import io.github.tiper.vigil.core.ui.resources.delete
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.feature.motion.resources.Res
import io.github.tiper.vigil.feature.motion.resources.clip_unavailable
import io.github.tiper.vigil.feature.motion.resources.event_saved
import io.github.tiper.vigil.feature.motion.resources.next_event
import io.github.tiper.vigil.feature.motion.resources.play_clip
import io.github.tiper.vigil.feature.motion.resources.previous_event
import io.github.tiper.vigil.feature.motion.resources.save_failed
import io.github.tiper.vigil.feature.motion.resources.save_picture
import io.github.tiper.vigil.feature.motion.resources.watch_live
import io.github.tiper.vigil.ui.components.MainButton
import io.github.tiper.vigil.ui.components.shadeFromBottom
import io.github.tiper.vigil.ui.components.shadeFromTop
import io.github.tiper.vigil.ui.feed.JpegImage
import io.github.tiper.vigil.ui.feed.Zoom
import io.github.tiper.vigil.ui.feed.zoomGestures
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.input.LastInput
import io.github.tiper.vigil.ui.input.lastInput
import io.github.tiper.vigil.ui.media.describe
import io.github.tiper.vigil.ui.motion.eventPicture
import io.github.tiper.vigil.ui.theme.VigilColors
import io.github.tiper.vigil.ui.time.formatClockTime
import io.github.tiper.vigil.ui.time.uses24HourClock
import io.github.tiper.vigil.ui.window.LARGE_TEXT
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/** One event at a time, full screen: swipe to the next, pinch to look closer. */
@OptIn(ExperimentalTime::class)
@Composable
internal fun EventPager(
    viewModel: MotionEventsViewModel,
    events: List<MotionEvent>,
    firstPage: Int,
    snackbar: SnackbarHostState,
    onWatch: (CameraId) -> Unit,
    onRecording: (MotionEvent) -> Unit,
    onDelete: (MotionEvent) -> Unit,
    onClose: () -> Unit,
) {
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = true,
        onBackCompleted = onClose,
    )
    val cameras by viewModel.cameras.collectAsStateWithLifecycle()
    val pager = rememberPagerState(firstPage) { events.size }
    val zooms = remember { mutableStateMapOf<String, Zoom>() }
    val current = events.getOrNull(pager.currentPage) ?: return
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun turnPage(delta: Int): Boolean {
        val target = (pager.targetPage + delta).coerceIn(events.indices)
        if (target == pager.targetPage) return false
        scope.launch { pager.animateScrollToPage(target) }
        return true
    }
    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black)
            .focusRequester(focus)
            .focusable()
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionRight, Key.PageDown -> turnPage(1)
                    Key.DirectionLeft, Key.PageUp -> turnPage(-1)
                    else -> false
                }
            },
    ) {
        HorizontalPager(
            state = pager,
            key = { events[it].id },
            userScrollEnabled = zooms[current.id]?.isZoomed != true,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            val event = events[page]
            val picture by eventPicture(event, viewModel::picture)
            val zoom = zooms[event.id] ?: Zoom.None
            JpegImage(
                jpeg = picture.jpeg,
                contentDescription = event.cameraName,
                contentScale = ContentScale.Fit,
                orientation = event.orientation,
                zoom = zoom,
                modifier = Modifier.fillMaxSize().zoomGestures(zoom) { zooms[event.id] = it },
            )
            if (picture.loading && event.hasPicture) CircularProgressIndicator(Modifier.align(Alignment.Center))
        }
        // The words and buttons must read on any picture, which reaches behind them on a sideways screen.
        Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(SHADE).shadeFromTop())
        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(SHADE).shadeFromBottom())
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onClose) {
                    Icon(VigilIcons.Back, contentDescription = stringResource(CoreRes.string.back), tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    Text(current.headline(), color = Color.White, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(formatClockTime(current.at, uses24HourClock()), color = Color.White.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
                }
                if (current.hasPicture) {
                    IconButton(
                        onClick = {
                            scope.launch {
                                val saved = viewModel.save(current)
                                snackbar.showSnackbar(
                                    if (saved == null) getString(Res.string.save_failed) else getString(Res.string.event_saved, describe(saved.location)),
                                )
                            }
                        },
                    ) {
                        Icon(VigilIcons.PhotoCamera, contentDescription = stringResource(Res.string.save_picture), tint = Color.White)
                    }
                }
                IconButton(onClick = { onDelete(current) }) {
                    Icon(Icons.Default.Delete, contentDescription = stringResource(CoreRes.string.delete), tint = Color.White)
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
                SnackbarHost(snackbar)
                // Mice can't swipe.
                if (events.size > 1 && lastInput != LastInput.Touch) {
                    IconButton(onClick = { turnPage(-1) }, enabled = pager.currentPage > 0, modifier = Modifier.align(Alignment.CenterStart)) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(Res.string.previous_event), tint = Color.White)
                    }
                    IconButton(onClick = { turnPage(1) }, enabled = pager.currentPage < events.lastIndex, modifier = Modifier.align(Alignment.CenterEnd)) {
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(Res.string.next_event), tint = Color.White)
                    }
                }
            }
            Buttons(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 560.dp).fillMaxWidth().padding(16.dp)) { room ->
                val recorded by remember(current.id) { viewModel.isRecorded(current) }.collectAsStateWithLifecycle(false)
                val playClip: () -> Unit = { scope.launch { if (!viewModel.play(current)) snackbar.showSnackbar(getString(Res.string.clip_unavailable)) } }
                // What happened comes first, where there's a video of it. The recordings go on either side of it, so they win.
                val play = if (recorded) ({ onRecording(current) }) else playClip.takeIf { current.clip != null }
                if (play != null) {
                    MainButton(onClick = play, modifier = room) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                        Text(stringResource(Res.string.play_clip), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 6.dp))
                    }
                }
                if (current.cameraId in cameras) {
                    Button(
                        onClick = { onWatch(current.cameraId) },
                        modifier = room,
                        colors = ButtonDefaults.buttonColors(containerColor = VigilColors.Control, contentColor = Color.White),
                    ) {
                        Text(stringResource(Res.string.watch_live), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

/** Side by side, or one above the other where the words have grown too long to share a line. */
@Composable
private fun Buttons(modifier: Modifier, content: @Composable (room: Modifier) -> Unit) {
    if (LocalDensity.current.fontScale > LARGE_TEXT) {
        Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) { content(Modifier.fillMaxWidth()) }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(12.dp)) { content(Modifier.weight(1f)) }
    }
}

/** How far the shade behind the words and the buttons reaches. */
private val SHADE = 120.dp
