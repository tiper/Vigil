package io.github.tiper.vigil.feature.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.cancel
import io.github.tiper.vigil.core.ui.resources.more_options
import io.github.tiper.vigil.core.ui.resources.show_stream_stats
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.feature.viewer.resources.Res
import io.github.tiper.vigil.feature.viewer.resources.camera_info
import io.github.tiper.vigil.feature.viewer.resources.edit_camera
import io.github.tiper.vigil.feature.viewer.resources.picture
import io.github.tiper.vigil.feature.viewer.resources.picture_hint
import io.github.tiper.vigil.feature.viewer.resources.picture_mode
import io.github.tiper.vigil.feature.viewer.resources.recordings
import io.github.tiper.vigil.feature.viewer.resources.restart
import io.github.tiper.vigil.feature.viewer.resources.restart_camera
import io.github.tiper.vigil.feature.viewer.resources.restart_camera_body
import io.github.tiper.vigil.feature.viewer.resources.restart_camera_title
import io.github.tiper.vigil.feature.viewer.resources.rotate
import io.github.tiper.vigil.feature.viewer.resources.sound_alerts
import io.github.tiper.vigil.feature.viewer.resources.tour_cameras
import io.github.tiper.vigil.ui.chrome.ChromeState
import io.github.tiper.vigil.ui.chrome.HoldWhile
import io.github.tiper.vigil.ui.components.ChoiceDialog
import io.github.tiper.vigil.ui.components.ConfirmDialog
import io.github.tiper.vigil.ui.components.MenuItem
import io.github.tiper.vigil.ui.components.OptionsMenu
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.notifications.NotificationAccess
import io.github.tiper.vigil.ui.theme.isApplePhone
import org.jetbrains.compose.resources.stringResource

/** Everything the viewer offers that isn't worth a button of its own. */
@Composable
internal fun ViewerMenu(
    viewModel: CameraViewerViewModel,
    camera: Camera?,
    chrome: ChromeState,
    notifications: NotificationAccess,
    /** Whether turning the picture goes here, for want of a button of its own. */
    canRotate: Boolean,
    onEdit: () -> Unit,
    /** Opens what the camera was recorded doing; `null` where nothing is. */
    onRecordings: (() -> Unit)?,
    canTour: Boolean,
    touring: Boolean,
    onTour: (Boolean) -> Unit,
) {
    val info = viewModel.info
    val showStreamStats by viewModel.showStreamStats.collectAsStateWithLifecycle()
    val soundAlerts by viewModel.soundAlerts.collectAsStateWithLifecycle()
    val rotation = camera?.orientation?.rotation?.takeIf { canRotate }
    val restartable = camera?.takeIf(info::canRestart)?.name
    var confirmRestart by remember { mutableStateOf(false) }
    val shownInfo by info.state.collectAsStateWithLifecycle()
    val controls by viewModel.controls.state.collectAsStateWithLifecycle()
    var choosingMode by remember { mutableStateOf(false) }
    if (choosingMode) {
        // Only what the camera can do, with what it streams in chosen, whatever was asked of it.
        ChoiceDialog(
            title = stringResource(Res.string.picture),
            options = controls.modes,
            selected = controls.mode,
            label = { stringResource(Res.string.picture_mode, it.sizeName, it.frameRate) },
            onSelect = viewModel.controls::setMode,
            onDismiss = { choosingMode = false },
            hint = stringResource(Res.string.picture_hint),
        )
    }
    Box {
        var open by remember { mutableStateOf(false) }
        // The dialogs live in the controls, so they mustn't fade while one's up.
        chrome.HoldWhile(open || confirmRestart || shownInfo != null || choosingMode)
        fun hear(on: Boolean) {
            if (on) notifications.request()
            viewModel.setSoundAlerts(on)
            // Refused before, an iPhone asks nothing and says nothing.
            if (on && isApplePhone && !notifications.allowed) viewModel.notificationsOff()
        }
        ChromeButton(VigilIcons.More, stringResource(CoreRes.string.more_options), onClick = { open = true })
        OptionsMenu(expanded = open, atTheEdge = true, onDismiss = { open = false }) {
            MenuItem(stringResource(Res.string.edit_camera), Icons.Default.Edit, onClick = onEdit)
            if (rotation != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.rotate)) },
                    // Stays open: it takes up to three to get a picture upright. Above what comes and goes as it turns, to stay under the finger.
                    leadingIcon = { Icon(VigilIcons.RotateRight, contentDescription = null) },
                    trailingIcon = { Text("${rotation.degrees}°") },
                    onClick = viewModel::rotate,
                )
            }
            if (onRecordings != null) MenuItem(stringResource(Res.string.recordings), VigilIcons.History, onClick = onRecordings)
            soundAlerts?.let {
                MenuItem(stringResource(Res.string.sound_alerts), VigilIcons.Hearing, checked = it, onClick = { hear(!it) })
            }
            MenuItem(
                stringResource(CoreRes.string.show_stream_stats),
                VigilIcons.Visibility,
                checked = showStreamStats,
                onClick = { viewModel.setShowStreamStats(!showStreamStats) },
            )
            if (canTour) MenuItem(stringResource(Res.string.tour_cameras), VigilIcons.SkipNext, checked = touring, onClick = { onTour(!touring) })
            if (controls.mode != null && controls.modes.isNotEmpty()) {
                MenuItem(stringResource(Res.string.picture), Icons.Default.Settings, onClick = { choosingMode = true })
            }
            if (camera != null && info.canShow(camera)) MenuItem(stringResource(Res.string.camera_info), Icons.Default.Info, onClick = info::show)
            if (restartable != null) MenuItem(stringResource(Res.string.restart_camera), Icons.Default.Refresh, onClick = { confirmRestart = true })
        }
    }
    shownInfo?.let { CameraInfoDialog(it, onSetClock = info::setClock, onDismiss = info::hide) }
    if (confirmRestart && restartable != null) {
        ConfirmDialog(
            title = stringResource(Res.string.restart_camera_title, restartable),
            body = stringResource(Res.string.restart_camera_body),
            confirm = stringResource(Res.string.restart),
            dismiss = stringResource(CoreRes.string.cancel),
            onConfirm = {
                confirmRestart = false
                info.restart()
            },
            onDismiss = { confirmRestart = false },
        )
    }
}
