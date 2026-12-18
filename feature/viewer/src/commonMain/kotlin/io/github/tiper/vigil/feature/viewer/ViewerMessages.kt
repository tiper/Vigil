package io.github.tiper.vigil.feature.viewer

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.notifications_off
import io.github.tiper.vigil.core.ui.resources.notifications_turn_on
import io.github.tiper.vigil.feature.viewer.resources.Res
import io.github.tiper.vigil.feature.viewer.resources.control_failed
import io.github.tiper.vigil.feature.viewer.resources.hold_to_talk
import io.github.tiper.vigil.feature.viewer.resources.microphone_failed
import io.github.tiper.vigil.feature.viewer.resources.microphone_refused
import io.github.tiper.vigil.feature.viewer.resources.ptz_aim_tip
import io.github.tiper.vigil.feature.viewer.resources.restart_failed
import io.github.tiper.vigil.feature.viewer.resources.restarting
import io.github.tiper.vigil.feature.viewer.resources.save_failed
import io.github.tiper.vigil.feature.viewer.resources.snapshot_saved
import io.github.tiper.vigil.feature.viewer.resources.speaker_failed
import io.github.tiper.vigil.ui.feed.Microphone
import io.github.tiper.vigil.ui.media.describe
import io.github.tiper.vigil.ui.notifications.NotificationAccess
import org.jetbrains.compose.resources.getString

/** Says what the viewer has to say, one message at a time, with a buzz for what went wrong. */
@Composable
internal fun rememberViewerMessages(viewModel: CameraViewerViewModel, microphone: Microphone?, notifications: NotificationAccess): SnackbarHostState {
    val haptics = LocalHapticFeedback.current
    val snackbar = remember { SnackbarHostState() }
    val openMicrophoneSettings by rememberUpdatedState(microphone?.let { it::openSettings })
    val openNotificationSettings by rememberUpdatedState(notifications.openSettings)
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { message ->
            if (message.isFailure) haptics.performHapticFeedback(HapticFeedbackType.Reject)
            val openSettings = when (message) {
                ViewerMessage.MicrophoneRefused -> openMicrophoneSettings
                ViewerMessage.NotificationsOff -> openNotificationSettings
                else -> null
            }
            val answer = snackbar.showSnackbar(
                when (message) {
                    is ViewerMessage.SnapshotSaved -> getString(Res.string.snapshot_saved, describe(message.media.location))
                    ViewerMessage.SaveFailed -> getString(Res.string.save_failed)
                    ViewerMessage.HoldToTalk -> getString(Res.string.hold_to_talk)
                    ViewerMessage.MicrophoneFailed -> getString(Res.string.microphone_failed)
                    ViewerMessage.MicrophoneRefused -> getString(Res.string.microphone_refused)
                    ViewerMessage.NotificationsOff -> getString(CoreRes.string.notifications_off)
                    ViewerMessage.AimTip -> getString(Res.string.ptz_aim_tip)
                    ViewerMessage.SpeakerFailed -> getString(Res.string.speaker_failed)
                    ViewerMessage.ControlFailed -> getString(Res.string.control_failed)
                    ViewerMessage.Restarting -> getString(Res.string.restarting)
                    ViewerMessage.RestartFailed -> getString(Res.string.restart_failed)
                },
                actionLabel = openSettings?.let { getString(CoreRes.string.notifications_turn_on) },
                duration = if (message == ViewerMessage.AimTip || openSettings != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (answer == SnackbarResult.ActionPerformed) openSettings?.invoke()
        }
    }
    return snackbar
}
