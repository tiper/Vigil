package io.github.tiper.vigil.feature.motion

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.feature.motion.resources.Res
import io.github.tiper.vigil.feature.motion.resources.dismiss
import io.github.tiper.vigil.ui.feed.JpegImage
import io.github.tiper.vigil.ui.focus.focusHighlight
import io.github.tiper.vigil.ui.window.LocalBannerRoom
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Shows [content] with a banner over it whenever a camera detects motion, except one being
 * watched: there's nothing to point out there.
 *
 * @param watching the cameras on screen, if any.
 * @param low whether the banner comes up from the bottom, which on most screens has the least under it to press.
 * @param above how much of the bottom to keep clear of, such as the tabs.
 * @param hold something else is being said, or a camera is being filled in, and this waits its turn.
 * @param small whether Vigil is down to a small window, where a banner would cover the picture.
 * @param inTheLog whether the event log is on screen, where a new event is already in sight.
 */
@Composable
fun MotionAlertHost(
    watching: Set<CameraId>,
    inTheLog: Boolean,
    low: Boolean,
    above: Dp,
    hold: Boolean,
    small: Boolean,
    onOpenCamera: (CameraId) -> Unit,
    viewModel: MotionAlertViewModel = metroViewModel(),
    content: @Composable () -> Unit,
) {
    // Read apart: the keyboard changes it every frame as it slides.
    val keyboard = WindowInsets.ime
    val density = LocalDensity.current
    val typing by remember(keyboard, density) { derivedStateOf { keyboard.getBottom(density) > 0 } }
    // It waits for what's being typed or read, which there's hardly room for beside it.
    val waits = typing || hold
    LaunchedEffect(waits) { viewModel.hold(waits) }
    val alert = viewModel.alert.collectAsStateWithLifecycle().value?.worthABanner(watching, inTheLog)?.takeUnless { waits || small }
    val from = if (low) 1 else -1
    val room = remember { mutableIntStateOf(0) }
    SideEffect { if (alert == null || !low) room.intValue = 0 }
    // What has to clear the banner already keeps clear of the tabs.
    val clear = with(LocalDensity.current) { above.roundToPx() }
    Box {
        CompositionLocalProvider(LocalBannerRoom provides room, content = content)
        AnimatedVisibility(
            visible = alert != null,
            enter = slideInVertically { from * it } + fadeIn(),
            exit = slideOutVertically { from * it } + fadeOut(),
            modifier = Modifier
                .align(if (low) Alignment.BottomCenter else Alignment.TopCenter)
                .safeDrawingPadding()
                // Below the top bar, whose way back it would otherwise cover.
                .then(if (low && alert != null) Modifier.onSizeChanged { room.intValue = it.height - clear } else Modifier)
                .padding(start = 12.dp, top = if (low) 0.dp else TOP_BAR_HEIGHT, end = 12.dp, bottom = if (low) above + 12.dp else 12.dp),
        ) {
            LastAlert(alert) { event ->
                MotionBanner(
                    event = event,
                    towards = from,
                    onOpen = {
                        viewModel.dismiss()
                        onOpenCamera(event.cameraId)
                    },
                    onDismiss = viewModel::dismiss,
                )
            }
        }
    }
}

/** This alert, unless what it's about is on screen already. */
internal fun MotionEvent.worthABanner(watching: Set<CameraId>, inTheLog: Boolean): MotionEvent? =
    takeUnless { inTheLog || cameraId in watching }

/** Remembers the most recent non-null [event] so the banner keeps its content while hiding. */
@Composable
private fun LastAlert(event: MotionEvent?, content: @Composable (MotionEvent) -> Unit) {
    val holder = remember { arrayOfNulls<MotionEvent>(1) }
    if (event != null) holder[0] = event
    holder[0]?.let { content(it) }
}

/** Tapping opens the camera; swiping it back where it came from, [towards] the top or the bottom, or the button, puts it away. */
@Composable
private fun MotionBanner(event: MotionEvent, towards: Int, onOpen: () -> Unit, onDismiss: () -> Unit) {
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    // It can arrive under a finger on its way to something else, which then meant that and not this.
    var settled by remember(event.id) { mutableStateOf(false) }
    LaunchedEffect(event.id) {
        delay(TOO_SOON)
        settled = true
    }
    val shape = RoundedCornerShape(16.dp)
    Surface(
        onClick = { if (settled) onOpen() },
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 6.dp,
        modifier = Modifier
            .widthIn(max = 480.dp)
            .fillMaxWidth()
            .focusHighlight(shape)
            .graphicsLayer { translationY = offset.value }
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { delta ->
                    // That way freely; the other only a little, to show it leads nowhere.
                    scope.launch { offset.snapTo(((offset.value + delta) * towards).coerceAtLeast(-MAX_PULL) * towards) }
                },
                onDragStopped = { velocity ->
                    if (offset.value * towards > DISMISS_DISTANCE || velocity * towards > DISMISS_VELOCITY) onDismiss() else offset.animateTo(0f)
                },
            )
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(start = 6.dp),
        ) {
            JpegImage(
                jpeg = event.jpeg,
                contentDescription = null,
                orientation = event.orientation,
                modifier = Modifier.size(width = 64.dp, height = 36.dp).clip(RoundedCornerShape(8.dp)),
            )
            Text(event.headline(), style = MaterialTheme.typography.bodyMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = stringResource(Res.string.dismiss))
            }
        }
    }
}

private val TOP_BAR_HEIGHT = 64.dp
private val TOO_SOON = 600.milliseconds
private const val MAX_PULL = 24f
private const val DISMISS_DISTANCE = 60f
private const val DISMISS_VELOCITY = 600f
