package io.github.tiper.vigil.feature.cameras.list

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.delete
import io.github.tiper.vigil.core.ui.resources.more_options
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.gridSource
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.domain.usecase.MoveCameraUseCase.Direction
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.edit
import io.github.tiper.vigil.feature.cameras.resources.move_earlier
import io.github.tiper.vigil.feature.cameras.resources.move_later
import io.github.tiper.vigil.feature.cameras.resources.sound_alerts
import io.github.tiper.vigil.ui.feed.CameraFeedView
import io.github.tiper.vigil.ui.feed.StreamStatsLabel
import io.github.tiper.vigil.ui.focus.focusHighlight
import kotlinx.coroutines.flow.Flow
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun CameraTile(
    camera: Camera,
    feed: Flow<CameraFeed>,
    stats: Flow<StreamStats?>,
    lifted: Boolean,
    canMoveEarlier: Boolean,
    canMoveLater: Boolean,
    onOpen: () -> Unit,
    onEdit: () -> Unit,
    onMove: (Direction) -> Unit,
    onDelete: () -> Unit,
    /** Whether this device is subscribed to the camera's sound alerts; `null` where it can't be. */
    soundAlerts: Boolean?,
    onSoundAlerts: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        onClick = onOpen,
        modifier = modifier.focusHighlight(CardDefaults.shape),
        elevation = CardDefaults.cardElevation(defaultElevation = if (lifted) 12.dp else 1.dp),
    ) {
        Box {
            CameraFeedView(
                feed = feed,
                contentDescription = camera.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxWidth().aspectRatio(16f / 9f),
                orientation = camera.orientation,
                pictureKey = camera.id.value,
                // A camera with a smaller stream of its own is light enough to show whole; one
                // without is shown whole while an Android device has room, and a keyframe at a time
                // otherwise, so that a weak phone has decoding left for the other cameras.
                smooth = camera.gridSource != null,
            )
            StreamStatsLabel(stats, Modifier.align(Alignment.BottomStart).padding(8.dp))
            // Out on the picture rather than in the menu, so which cameras this device hears is plain at a glance.
            if (soundAlerts != null) {
                IconToggleButton(
                    checked = soundAlerts,
                    onCheckedChange = onSoundAlerts,
                    colors = IconButtonDefaults.iconToggleButtonColors(
                        containerColor = Color.Black.copy(alpha = 0.45f),
                        contentColor = Color.White,
                        checkedContainerColor = MaterialTheme.colorScheme.primary,
                        checkedContentColor = MaterialTheme.colorScheme.onPrimary,
                    ),
                    modifier = Modifier.align(Alignment.TopEnd).padding(4.dp),
                ) {
                    Icon(
                        if (soundAlerts) Icons.Filled.Notifications else Icons.Outlined.Notifications,
                        contentDescription = stringResource(Res.string.sound_alerts),
                    )
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 16.dp)) {
            Text(
                text = camera.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Box {
                var menuOpen by remember { mutableStateOf(false) }
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = stringResource(CoreRes.string.more_options))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    val close = { menuOpen = false }
                    MenuItem(stringResource(Res.string.edit), Icons.Default.Edit, onClick = { close(); onEdit() })
                    MenuItem(
                        stringResource(Res.string.move_earlier),
                        Icons.Default.KeyboardArrowUp,
                        enabled = canMoveEarlier,
                        onClick = { close(); onMove(Direction.Earlier) },
                    )
                    MenuItem(
                        stringResource(Res.string.move_later),
                        Icons.Default.KeyboardArrowDown,
                        enabled = canMoveLater,
                        onClick = { close(); onMove(Direction.Later) },
                    )
                    MenuItem(stringResource(CoreRes.string.delete), Icons.Default.Delete, onClick = { close(); onDelete() })
                }
            }
        }
    }
}

@Composable
private fun MenuItem(text: String, icon: ImageVector, enabled: Boolean = true, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        enabled = enabled,
        onClick = onClick,
    )
}
