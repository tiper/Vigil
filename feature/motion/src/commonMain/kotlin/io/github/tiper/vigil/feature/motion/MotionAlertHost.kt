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
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.feature.motion.resources.Res
import io.github.tiper.vigil.feature.motion.resources.dismiss
import io.github.tiper.vigil.ui.feed.JpegImage
import io.github.tiper.vigil.ui.focus.focusHighlight
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/**
 * Shows [content] with a banner on top whenever a camera detects motion, except the one being
 * watched: there's nothing to point out there.
 *
 * @param watching the camera on screen, if any.
 * @param inTheLog whether the event log is on screen, where a new event is already in sight.
 */
@Composable
fun MotionAlertHost(
    watching: CameraId?,
    inTheLog: Boolean,
    onOpenCamera: (CameraId) -> Unit,
    viewModel: MotionAlertViewModel = metroViewModel(),
    content: @Composable () -> Unit,
) {
    val alert = viewModel.alert.collectAsStateWithLifecycle().value?.takeUnless { inTheLog || it.cameraId == watching }
    Box {
        content()
        AnimatedVisibility(
            visible = alert != null,
            enter = slideInVertically { -it } + fadeIn(),
            exit = slideOutVertically { -it } + fadeOut(),
            // Below the top bar, whose way back it would otherwise cover.
            modifier = Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(start = 12.dp, top = TOP_BAR_HEIGHT, end = 12.dp),
        ) {
            LastAlert(alert) { event ->
                MotionBanner(
                    event = event,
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

/** Remembers the most recent non-null [event] so the banner keeps its content while hiding. */
@Composable
private fun LastAlert(event: MotionEvent?, content: @Composable (MotionEvent) -> Unit) {
    val holder = remember { arrayOfNulls<MotionEvent>(1) }
    if (event != null) holder[0] = event
    holder[0]?.let { content(it) }
}

/** Tapping opens the camera; swiping it upwards, or the button, puts it away. */
@Composable
private fun MotionBanner(event: MotionEvent, onOpen: () -> Unit, onDismiss: () -> Unit) {
    val offset = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    Surface(
        onClick = onOpen,
        shape = RoundedCornerShape(16.dp),
        tonalElevation = 6.dp,
        shadowElevation = 6.dp,
        modifier = Modifier
            .widthIn(max = 480.dp)
            .fillMaxWidth()
            .focusHighlight()
            .graphicsLayer { translationY = offset.value }
            .draggable(
                orientation = Orientation.Vertical,
                state = rememberDraggableState { delta ->
                    // Up freely; down only a little, to show that way leads nowhere.
                    scope.launch { offset.snapTo((offset.value + delta).coerceAtMost(MAX_PULL)) }
                },
                onDragStopped = { velocity ->
                    if (offset.value < -DISMISS_DISTANCE || velocity < -DISMISS_VELOCITY) onDismiss() else offset.animateTo(0f)
                },
            )
            .semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.padding(8.dp),
        ) {
            JpegImage(
                jpeg = event.jpeg,
                contentDescription = null,
                orientation = event.orientation,
                modifier = Modifier.size(width = 96.dp, height = 54.dp).clip(RoundedCornerShape(8.dp)),
            )
            Text(event.headline(), maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            IconButton(onClick = onDismiss) {
                Icon(Icons.Default.Close, contentDescription = stringResource(Res.string.dismiss))
            }
        }
    }
}

private val TOP_BAR_HEIGHT = 64.dp
private const val MAX_PULL = 24f
private const val DISMISS_DISTANCE = 60f
private const val DISMISS_VELOCITY = 600f
