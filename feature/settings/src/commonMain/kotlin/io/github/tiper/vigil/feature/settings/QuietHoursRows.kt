package io.github.tiper.vigil.feature.settings

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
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
import io.github.tiper.vigil.ui.time.TimeChooser
import io.github.tiper.vigil.ui.time.formatMinuteOfDay
import io.github.tiper.vigil.ui.time.uses24HourClock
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

@Composable
private fun TimeRow(title: String, minute: Int, onChange: (Int) -> Unit) {
    var picking by rememberSaveable { mutableStateOf(false) }
    val is24Hour = uses24HourClock()
    ActionRow(title, body = formatMinuteOfDay(minute, is24Hour), onClick = { picking = true })
    if (picking) {
        var chosen by rememberSaveable { mutableStateOf(minute) }
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text(title) },
            text = { TimeChooser(chosen, is24Hour, onChange = { chosen = it }) },
            confirmButton = {
                TextButton(
                    onClick = {
                        picking = false
                        onChange(chosen)
                    },
                ) { Text(stringResource(Res.string.time_ok)) }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(CoreRes.string.cancel)) } },
        )
    }
}
