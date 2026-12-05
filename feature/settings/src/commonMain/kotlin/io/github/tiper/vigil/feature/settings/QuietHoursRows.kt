package io.github.tiper.vigil.feature.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.cancel
import io.github.tiper.vigil.domain.model.QuietHours
import io.github.tiper.vigil.feature.settings.resources.Res
import io.github.tiper.vigil.feature.settings.resources.quiet_from
import io.github.tiper.vigil.feature.settings.resources.quiet_hours
import io.github.tiper.vigil.feature.settings.resources.quiet_hours_body
import io.github.tiper.vigil.feature.settings.resources.quiet_until
import io.github.tiper.vigil.feature.settings.resources.time_ok
import io.github.tiper.vigil.ui.components.ActionRow
import io.github.tiper.vigil.ui.components.SwitchRow
import org.jetbrains.compose.resources.stringResource

/** Nights, unless changed. */
private val DEFAULT_HOURS = QuietHours(start = 22 * 60, end = 7 * 60)

@Composable
internal fun QuietHoursRows(viewModel: SettingsViewModel) {
    val hours = viewModel.state.collectAsStateWithLifecycle().value.quietHours
    SwitchRow(
        stringResource(Res.string.quiet_hours),
        body = stringResource(Res.string.quiet_hours_body),
        checked = hours != null,
        onCheckedChange = { on -> viewModel.quietHours(DEFAULT_HOURS.takeIf { on }) },
    )
    if (hours != null) {
        TimeRow(stringResource(Res.string.quiet_from), hours.start) { viewModel.quietHours(hours.copy(start = it)) }
        TimeRow(stringResource(Res.string.quiet_until), hours.end) { viewModel.quietHours(hours.copy(end = it)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TimeRow(title: String, minute: Int, onChange: (Int) -> Unit) {
    var picking by remember { mutableStateOf(false) }
    ActionRow(title, body = clockTime(minute), onClick = { picking = true })
    if (picking) {
        val picker = rememberTimePickerState(initialHour = minute / 60, initialMinute = minute % 60, is24Hour = true)
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(title) },
            text = { TimePicker(picker) },
            confirmButton = {
                TextButton(
                    onClick = {
                        picking = false
                        onChange(picker.hour * 60 + picker.minute)
                    },
                ) { Text(stringResource(Res.string.time_ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(CoreRes.string.cancel)) } },
        )
    }
}

private fun clockTime(minute: Int) = "${(minute / 60).toString().padStart(2, '0')}:${(minute % 60).toString().padStart(2, '0')}"
