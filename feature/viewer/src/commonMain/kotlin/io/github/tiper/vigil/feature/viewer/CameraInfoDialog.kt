package io.github.tiper.vigil.feature.viewer

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.close
import io.github.tiper.vigil.feature.viewer.resources.Res
import io.github.tiper.vigil.feature.viewer.resources.camera_info
import io.github.tiper.vigil.feature.viewer.resources.camera_info_address
import io.github.tiper.vigil.feature.viewer.resources.camera_info_clock
import io.github.tiper.vigil.feature.viewer.resources.camera_info_failed
import io.github.tiper.vigil.feature.viewer.resources.camera_info_firmware
import io.github.tiper.vigil.feature.viewer.resources.camera_info_hardware
import io.github.tiper.vigil.feature.viewer.resources.camera_info_make
import io.github.tiper.vigil.feature.viewer.resources.camera_info_model
import io.github.tiper.vigil.feature.viewer.resources.camera_info_serial
import io.github.tiper.vigil.feature.viewer.resources.clock_ahead
import io.github.tiper.vigil.feature.viewer.resources.clock_behind
import io.github.tiper.vigil.feature.viewer.resources.clock_failed
import io.github.tiper.vigil.feature.viewer.resources.clock_right
import io.github.tiper.vigil.feature.viewer.resources.clock_unknown
import io.github.tiper.vigil.feature.viewer.resources.duration_days
import io.github.tiper.vigil.feature.viewer.resources.duration_hours
import io.github.tiper.vigil.feature.viewer.resources.duration_minutes
import io.github.tiper.vigil.feature.viewer.resources.duration_seconds
import io.github.tiper.vigil.feature.viewer.resources.set_clock
import kotlin.time.Duration
import org.jetbrains.compose.resources.stringResource

/** What the camera says it is, and its clock, which can be put right from here when it's wrong. */
@Composable
internal fun CameraInfoDialog(state: CameraInfoState, onSetClock: () -> Unit, onDismiss: () -> Unit) {
    val shown = state as? CameraInfoState.Shown
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.camera_info)) },
        text = {
            when (state) {
                CameraInfoState.Loading -> CircularProgressIndicator(Modifier.size(32.dp))
                CameraInfoState.Failed -> Text(stringResource(Res.string.camera_info_failed))
                is CameraInfoState.Shown -> InfoRows(state)
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(CoreRes.string.close)) }
        },
        dismissButton = shown?.takeIf { it.clockWrong }?.let {
            {
                TextButton(onClick = onSetClock, enabled = !it.settingClock) {
                    if (it.settingClock) {
                        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(stringResource(Res.string.set_clock))
                }
            }
        },
    )
}

@Composable
private fun InfoRows(state: CameraInfoState.Shown) {
    val info = state.info
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        InfoRow(stringResource(Res.string.camera_info_make), info.manufacturer)
        InfoRow(stringResource(Res.string.camera_info_model), info.model)
        InfoRow(stringResource(Res.string.camera_info_firmware), info.firmware)
        InfoRow(stringResource(Res.string.camera_info_serial), info.serialNumber)
        InfoRow(stringResource(Res.string.camera_info_hardware), info.hardwareId)
        InfoRow(stringResource(Res.string.camera_info_address), info.address)
        val offset = info.clockOffset
        InfoRow(
            stringResource(Res.string.camera_info_clock),
            when {
                offset == null -> stringResource(Res.string.clock_unknown)
                !state.clockWrong -> stringResource(Res.string.clock_right)
                offset.isPositive() -> stringResource(Res.string.clock_ahead, spoken(offset))
                else -> stringResource(Res.string.clock_behind, spoken(offset.absoluteValue))
            },
        )
        if (state.clockFailed) Text(stringResource(Res.string.clock_failed), color = MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun InfoRow(label: String, value: String?) {
    value ?: return
    Row(verticalAlignment = Alignment.Top) {
        Text(label, Modifier.width(112.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value)
    }
}

/** [duration] in its largest whole unit, as in "4 min". */
@Composable
private fun spoken(duration: Duration): String = when {
    duration.inWholeDays > 0 -> stringResource(Res.string.duration_days, duration.inWholeDays.toInt())
    duration.inWholeHours > 0 -> stringResource(Res.string.duration_hours, duration.inWholeHours.toInt())
    duration.inWholeMinutes > 0 -> stringResource(Res.string.duration_minutes, duration.inWholeMinutes.toInt())
    else -> stringResource(Res.string.duration_seconds, duration.inWholeSeconds.toInt())
}
