package io.github.tiper.vigil.feature.cameras.list

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.delete
import io.github.tiper.vigil.core.ui.resources.feed_reconnecting
import io.github.tiper.vigil.core.ui.resources.feed_stalled
import io.github.tiper.vigil.core.ui.resources.more_options
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.domain.usecase.MoveCameraUseCase.Direction
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.edit
import io.github.tiper.vigil.feature.cameras.resources.last_seen
import io.github.tiper.vigil.feature.cameras.resources.move_earlier
import io.github.tiper.vigil.feature.cameras.resources.move_later
import io.github.tiper.vigil.feature.cameras.resources.sound_alerts
import io.github.tiper.vigil.feature.cameras.resources.sound_alerts_turn_off
import io.github.tiper.vigil.feature.cameras.resources.sound_alerts_turn_on
import io.github.tiper.vigil.ui.components.MenuItem
import io.github.tiper.vigil.ui.components.OptionsMenu
import io.github.tiper.vigil.ui.components.shadeFromBottom
import io.github.tiper.vigil.ui.feed.CameraFeedView
import io.github.tiper.vigil.ui.feed.FeedStatus
import io.github.tiper.vigil.ui.feed.StreamStatsLabel
import io.github.tiper.vigil.ui.feed.title
import io.github.tiper.vigil.ui.focus.focusHighlight
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.input.LastInput
import io.github.tiper.vigil.ui.input.lastInput
import io.github.tiper.vigil.ui.motion.label
import io.github.tiper.vigil.ui.theme.VigilColors
import io.github.tiper.vigil.ui.time.formatTimeOfDay
import io.github.tiper.vigil.ui.time.uses24HourClock
import io.github.tiper.vigil.ui.window.LARGE_TEXT
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.flow.Flow
import org.jetbrains.compose.resources.stringResource

/**
 * A camera's picture with its name on it and nothing to press: held, it offers what can be done with
 * it, or is carried to another place. A remote and a mouse get a button for that, and a screen
 * reader has it as actions.
 */
@OptIn(ExperimentalTime::class)
@Composable
internal fun CameraTile(
    camera: Camera,
    feed: Flow<CameraFeed>,
    stats: Flow<StreamStats?>,
    /** What the camera saw last, if that was lately. */
    lastSeen: MotionEvent?,
    lifted: Boolean,
    canMoveEarlier: Boolean,
    canMoveLater: Boolean,
    menuOpen: Boolean,
    onMenu: (open: Boolean) -> Unit,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onMove: (Direction) -> Unit,
    onDelete: () -> Unit,
    /** Whether this device is subscribed to the camera's sound alerts; `null` where it can't be. */
    soundAlerts: Boolean?,
    onSoundAlerts: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val edit = stringResource(Res.string.edit)
    val earlier = stringResource(Res.string.move_earlier)
    val later = stringResource(Res.string.move_later)
    val delete = stringResource(CoreRes.string.delete)
    val sound = stringResource(Res.string.sound_alerts)
    val soundSwitch = stringResource(if (soundAlerts == true) Res.string.sound_alerts_turn_off else Res.string.sound_alerts_turn_on)
    val seen = lastSeen?.let { stringResource(Res.string.last_seen, it.detection.label(), formatTimeOfDay(it.at, uses24HourClock())) }
    var failure by remember { mutableStateOf<FeedFailure?>(null) }
    var status by remember { mutableStateOf<FeedStatus?>(null) }
    val frozen = when (status) {
        FeedStatus.Reconnecting -> stringResource(CoreRes.string.feed_reconnecting)
        FeedStatus.Stalled -> stringResource(CoreRes.string.feed_stalled)
        else -> null
    }
    // The whole of it, also while the words themselves are scrolled out of sight.
    val spoken = listOfNotNull(camera.name, sound.takeIf { soundAlerts == true }, frozen, failure?.title() ?: seen).joinToString()
    val scale by animateFloatAsState(if (lifted) 1.04f else 1f)
    Card(
        onClick = onOpen,
        modifier = modifier
            .scale(scale)
            .focusHighlight(CardDefaults.shape)
            .onKeyEvent { event ->
                (event.key == Key.Menu).also { if (it && event.type == KeyEventType.KeyUp) onMenu(true) }
            }
            .onSecondaryClick { onMenu(true) }
            .semantics {
                contentDescription = spoken
                customActions = buildList {
                    add(CustomAccessibilityAction(edit) { onEdit(); true })
                    if (soundAlerts != null) add(CustomAccessibilityAction(soundSwitch) { onSoundAlerts(!soundAlerts); true })
                    if (canMoveEarlier) add(CustomAccessibilityAction(earlier) { onMove(Direction.Earlier); true })
                    if (canMoveLater) add(CustomAccessibilityAction(later) { onMove(Direction.Later); true })
                    add(CustomAccessibilityAction(delete) { onDelete(); true })
                }
            },
        elevation = CardDefaults.cardElevation(defaultElevation = if (lifted) 12.dp else 0.dp),
    ) {
        // Every tile the same size, however big the words on it.
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f)) {
            CameraFeedView(
                feed = feed,
                // The name is on it.
                contentDescription = null,
                contentScale = ContentScale.Crop,
                // All of it is said by the tile as a whole, which would otherwise say it twice.
                modifier = Modifier.fillMaxSize().clearAndSetSemantics {},
                orientation = camera.orientation,
                pictureKey = camera.id.value,
                // So that a weak phone has decoding left for the other cameras.
                smooth = false,
                onStatus = { status = it },
                onFailure = { failure = it },
            )
            // Short of the button in the other corner.
            StreamStatsLabel(stats, Modifier.align(Alignment.TopStart).padding(start = 8.dp, top = 8.dp, end = if (lastInput == LastInput.Touch) 8.dp else 60.dp))
            Column(
                Modifier
                    .align(Alignment.BottomStart)
                    .clearAndSetSemantics {}
                    .fillMaxWidth()
                    .shadeFromBottom(alpha = 0.7f)
                    .padding(start = 12.dp, top = 24.dp, end = 12.dp, bottom = 8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = camera.name,
                        color = Color.White,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    // Which cameras this device hears stays plain at a glance.
                    if (soundAlerts == true) Icon(VigilIcons.Hearing, contentDescription = null, tint = Color.White, modifier = Modifier.size(16.dp))
                }
                (failure?.title() ?: seen)?.let { caption ->
                    Text(
                        text = caption,
                        color = Color.White.copy(alpha = 0.85f),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = if (failure != null && LocalDensity.current.fontScale <= LARGE_TEXT) 2 else 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val menu = @Composable {
                OptionsMenu(expanded = menuOpen, onDismiss = { onMenu(false) }) {
                    MenuItem(edit, Icons.Default.Edit, onClick = onEdit)
                    if (soundAlerts != null) {
                        MenuItem(sound, VigilIcons.Hearing, checked = soundAlerts, onClick = { onSoundAlerts(!soundAlerts) })
                    }
                    MenuItem(earlier, Icons.Default.KeyboardArrowUp, enabled = canMoveEarlier, onClick = { onMove(Direction.Earlier) })
                    MenuItem(later, Icons.Default.KeyboardArrowDown, enabled = canMoveLater, onClick = { onMove(Direction.Later) })
                    MenuItem(delete, Icons.Default.Delete, destructive = true, onClick = onDelete)
                }
            }
            // Held, the menu lines up with the tile it's about and leaves it in sight.
            if (lastInput == LastInput.Touch) {
                Box(Modifier.matchParentSize()) { menu() }
            } else {
                Box(Modifier.align(Alignment.TopEnd)) {
                    IconButton(
                        onClick = { onMenu(true) },
                        colors = IconButtonDefaults.iconButtonColors(containerColor = VigilColors.Control, contentColor = Color.White),
                        modifier = Modifier.padding(4.dp).focusHighlight(CircleShape),
                    ) {
                        Icon(VigilIcons.More, contentDescription = stringResource(CoreRes.string.more_options))
                    }
                    menu()
                }
            }
        }
    }
}

/** A mouse's other button. */
private fun Modifier.onSecondaryClick(onClick: () -> Unit): Modifier = composed {
    val click by rememberUpdatedState(onClick)
    pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Press && event.buttons.isSecondaryPressed) {
                    event.changes.forEach { it.consume() }
                    click()
                }
            }
        }
    }
}
