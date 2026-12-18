package io.github.tiper.vigil.feature.viewer

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.back
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Rotation
import io.github.tiper.vigil.feature.viewer.resources.Res
import io.github.tiper.vigil.feature.viewer.resources.next_camera
import io.github.tiper.vigil.feature.viewer.resources.picture
import io.github.tiper.vigil.feature.viewer.resources.previous_camera
import io.github.tiper.vigil.feature.viewer.resources.rotate_picture
import io.github.tiper.vigil.feature.viewer.resources.status_connecting
import io.github.tiper.vigil.feature.viewer.resources.status_live
import io.github.tiper.vigil.feature.viewer.resources.status_offline
import io.github.tiper.vigil.feature.viewer.resources.status_reconnecting
import io.github.tiper.vigil.feature.viewer.resources.status_stalled
import io.github.tiper.vigil.feature.viewer.resources.stop_tour
import io.github.tiper.vigil.feature.viewer.resources.touring
import io.github.tiper.vigil.ui.components.shadeFromTop
import io.github.tiper.vigil.ui.feed.FeedStatus
import io.github.tiper.vigil.ui.focus.focusHighlight
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.theme.VigilColors
import org.jetbrains.compose.resources.stringResource

/** White over the picture, the theme's colour beside it. */
private val LocalChromeColor = compositionLocalOf { Color.White }

/** Keeps white words readable on a pale wall. */
private val PICTURE_SHADOW = Shadow(Color.Black.copy(alpha = 0.6f), blurRadius = 8f)

/** The camera's name and how its picture is doing, between Back and [actions], with a shade if [overPicture]. */
@Composable
internal fun ViewerTopBar(
    name: String,
    overPicture: Boolean,
    status: FeedStatus?,
    onBack: () -> Unit,
    backFocus: FocusRequester,
    actions: @Composable RowScope.() -> Unit,
) {
    CompositionLocalProvider(LocalChromeColor provides if (overPicture) Color.White else MaterialTheme.colorScheme.onBackground) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .then(if (overPicture) Modifier.shadeFromTop() else Modifier)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))
                // The shade needs room to fade out in.
                .padding(bottom = if (overPicture) 16.dp else 8.dp),
        ) {
            ChromeButton(
                VigilIcons.Back,
                stringResource(CoreRes.string.back),
                onClick = onBack,
                modifier = Modifier.focusRequester(backFocus),
            )
            Column(Modifier.weight(1f)) {
                Text(
                    text = name,
                    color = LocalChromeColor.current,
                    style = MaterialTheme.typography.titleMedium.copy(shadow = PICTURE_SHADOW.takeIf { overPicture }),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.semantics { heading() },
                )
                status?.let { StatusLine(it, overPicture) }
            }
            actions()
        }
    }
}

@Composable
private fun StatusLine(status: FeedStatus, overPicture: Boolean) {
    val (color, words) = when (status) {
        FeedStatus.Connecting -> VigilColors.Waiting to Res.string.status_connecting
        FeedStatus.Live -> VigilColors.Live to Res.string.status_live
        FeedStatus.Stalled -> VigilColors.Waiting to Res.string.status_stalled
        FeedStatus.Reconnecting -> VigilColors.Waiting to Res.string.status_reconnecting
        FeedStatus.Failed -> VigilColors.Record to Res.string.status_offline
    }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    ) {
        Box(Modifier.size(8.dp).background(color, CircleShape))
        Text(stringResource(words), color = LocalChromeColor.current.copy(alpha = 0.85f), style = MaterialTheme.typography.labelMedium.copy(shadow = PICTURE_SHADOW.takeIf { overPicture }))
    }
}

/** Ringed when a remote is on it. */
@Composable
internal fun ChromeButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color = LocalChromeColor.current,
) {
    IconButton(onClick = onClick, modifier = modifier.focusHighlight(CircleShape)) {
        Icon(icon, contentDescription = description, tint = tint)
    }
}

/** Turns the picture a quarter clockwise each press, like turning a photo, saved for everywhere the camera shows. */
@Composable
internal fun RotateButton(rotation: Rotation, onRotate: () -> Unit) {
    ChromeButton(
        VigilIcons.RotateRight,
        stringResource(Res.string.rotate_picture, rotation.degrees),
        onClick = onRotate,
    )
}

/** Shows a tour is going, and stops it. */
@Composable
internal fun TourChip(onStop: () -> Unit, modifier: Modifier = Modifier) {
    AssistChip(
        onClick = onStop,
        label = { Text(stringResource(Res.string.touring)) },
        trailingIcon = { Icon(Icons.Default.Close, contentDescription = stringResource(Res.string.stop_tour)) },
        colors = AssistChipDefaults.assistChipColors(
            containerColor = VigilColors.Control,
            labelColor = Color.White,
            trailingIconContentColor = Color.White,
        ),
        border = null,
        modifier = modifier,
    )
}

@Composable
internal fun BoxScope.SwitchArrows(neighbours: CameraViewerViewModel.Neighbours, onSwitchCamera: (CameraId) -> Unit) {
    val colors = IconButtonDefaults.iconButtonColors(containerColor = VigilColors.Control, contentColor = Color.White)
    IconButton(
        onClick = { onSwitchCamera(neighbours.previous) },
        colors = colors,
        modifier = Modifier.align(Alignment.CenterStart).safeDrawingPadding().padding(8.dp).focusHighlight(CircleShape),
    ) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = stringResource(Res.string.previous_camera))
    }
    IconButton(
        onClick = { onSwitchCamera(neighbours.next) },
        colors = colors,
        modifier = Modifier.align(Alignment.CenterEnd).safeDrawingPadding().padding(8.dp).focusHighlight(CircleShape),
    ) {
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = stringResource(Res.string.next_camera))
    }
}

/** The arrows for a screen reader, which can't swipe: nothing to see or to catch a finger, just something to find and press. */
@Composable
internal fun BoxScope.SpokenSwitchArrows(neighbours: CameraViewerViewModel.Neighbours, onSwitchCamera: (CameraId) -> Unit) {
    SpokenButton(stringResource(Res.string.previous_camera), Alignment.CenterStart) { onSwitchCamera(neighbours.previous) }
    SpokenButton(stringResource(Res.string.next_camera), Alignment.CenterEnd) { onSwitchCamera(neighbours.next) }
}

@Composable
private fun BoxScope.SpokenButton(label: String, alignment: Alignment, onPress: () -> Unit) {
    Box(
        Modifier.align(alignment).safeDrawingPadding().padding(8.dp).size(48.dp).semantics {
            contentDescription = label
            role = Role.Button
            onClick {
                onPress()
                true
            }
        },
    )
}
