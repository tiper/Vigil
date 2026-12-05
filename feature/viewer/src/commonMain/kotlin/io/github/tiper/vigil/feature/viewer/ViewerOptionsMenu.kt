package io.github.tiper.vigil.feature.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.cancel
import io.github.tiper.vigil.core.ui.resources.more_options
import io.github.tiper.vigil.core.ui.resources.show_stream_stats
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
import io.github.tiper.vigil.feature.viewer.resources.sound_alerts
import io.github.tiper.vigil.feature.viewer.resources.tour_cameras
import io.github.tiper.vigil.ui.chrome.ChromeState
import io.github.tiper.vigil.ui.components.ChoiceDialog
import io.github.tiper.vigil.ui.components.ConfirmDialog
import io.github.tiper.vigil.ui.icons.VigilIcons
import org.jetbrains.compose.resources.stringResource

/** Everything the viewer offers that isn't worth a button of its own. */
@Composable
internal fun OptionsMenu(
    info: ViewerInfo,
    cameraControls: ViewerControls,
    chrome: ChromeState,
    showStreamStats: Boolean,
    onShowStreamStats: (Boolean) -> Unit,
    onEdit: () -> Unit,
    /** Opens what the camera was recorded doing; `null` where nothing is. */
    onRecordings: (() -> Unit)?,
    /** The camera's name, if it can be restarted from here. */
    restartable: String?,
    hasInfo: Boolean,
    canTour: Boolean,
    touring: Boolean,
    onTour: (Boolean) -> Unit,
    /** Whether this device is subscribed to the camera's sound alerts; `null` where it can't be. */
    soundAlerts: Boolean?,
    onSoundAlerts: (Boolean) -> Unit,
) {
    var confirmRestart by remember { mutableStateOf(false) }
    val shownInfo by info.state.collectAsStateWithLifecycle()
    val controls by cameraControls.state.collectAsStateWithLifecycle()
    var choosingMode by remember { mutableStateOf(false) }
    if (choosingMode) {
        // Only what the camera can do, with what it streams in chosen, whatever was asked of it.
        ChoiceDialog(
            title = stringResource(Res.string.picture),
            options = controls.modes,
            selected = controls.mode,
            label = { stringResource(Res.string.picture_mode, it.sizeName, it.frameRate) },
            onSelect = cameraControls::setMode,
            onDismiss = { choosingMode = false },
            hint = stringResource(Res.string.picture_hint),
        )
    }
    Box {
        var open by remember { mutableStateOf(false) }
        // The dialogs live in the controls, so they mustn't fade while one's up.
        LaunchedEffect(open, confirmRestart, shownInfo, choosingMode) {
            chrome.menuOpen = open || confirmRestart || shownInfo != null || choosingMode
        }
        ChromeButton(Icons.Default.MoreVert, stringResource(CoreRes.string.more_options), onClick = { open = true })
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(Res.string.edit_camera)) },
                leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                onClick = {
                    open = false
                    onEdit()
                },
            )
            if (onRecordings != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.recordings)) },
                    leadingIcon = { Icon(VigilIcons.History, contentDescription = null) },
                    onClick = {
                        open = false
                        onRecordings()
                    },
                )
            }
            if (soundAlerts != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.sound_alerts)) },
                    trailingIcon = { Checkbox(checked = soundAlerts, onCheckedChange = null) },
                    onClick = {
                        open = false
                        onSoundAlerts(!soundAlerts)
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(CoreRes.string.show_stream_stats)) },
                trailingIcon = { Checkbox(checked = showStreamStats, onCheckedChange = null) },
                onClick = {
                    open = false
                    onShowStreamStats(!showStreamStats)
                },
            )
            if (canTour) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.tour_cameras)) },
                    trailingIcon = { Checkbox(checked = touring, onCheckedChange = null) },
                    onClick = {
                        open = false
                        onTour(!touring)
                    },
                )
            }
            if (controls.mode != null && controls.modes.isNotEmpty()) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.picture)) },
                    onClick = {
                        open = false
                        choosingMode = true
                    },
                )
            }
            if (hasInfo) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.camera_info)) },
                    leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                    onClick = {
                        open = false
                        info.show()
                    },
                )
            }
            if (restartable != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.restart_camera)) },
                    leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                    onClick = {
                        open = false
                        confirmRestart = true
                    },
                )
            }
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
