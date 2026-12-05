package io.github.tiper.vigil.feature.lock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.cancel
import io.github.tiper.vigil.feature.lock.AppLockSettingsViewModel.Problem
import io.github.tiper.vigil.feature.lock.resources.Res
import io.github.tiper.vigil.feature.lock.resources.lock_change_pin
import io.github.tiper.vigil.feature.lock.resources.lock_current_pin
import io.github.tiper.vigil.feature.lock.resources.lock_new_pin
import io.github.tiper.vigil.feature.lock.resources.lock_off_body
import io.github.tiper.vigil.feature.lock.resources.lock_on_body
import io.github.tiper.vigil.feature.lock.resources.lock_pin_mismatch
import io.github.tiper.vigil.feature.lock.resources.lock_pin_saved
import io.github.tiper.vigil.feature.lock.resources.lock_pin_too_short
import io.github.tiper.vigil.feature.lock.resources.lock_repeat_pin
import io.github.tiper.vigil.feature.lock.resources.lock_save_pin
import io.github.tiper.vigil.feature.lock.resources.lock_settings_title
import io.github.tiper.vigil.feature.lock.resources.lock_turn_off
import io.github.tiper.vigil.feature.lock.resources.lock_turn_on
import io.github.tiper.vigil.feature.lock.resources.lock_not_saved
import io.github.tiper.vigil.feature.lock.resources.lock_wrong_pin_plain
import io.github.tiper.vigil.ui.components.BackTopBar
import io.github.tiper.vigil.ui.components.ProblemText
import org.jetbrains.compose.resources.stringResource

@Composable
fun AppLockSettingsScreen(onBack: () -> Unit, viewModel: AppLockSettingsViewModel = metroViewModel()) {
    val enabled by viewModel.isEnabled.collectAsStateWithLifecycle()
    val form by viewModel.form.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            BackTopBar(stringResource(Res.string.lock_settings_title), onBack)
        },
    ) { padding ->
        val isOn = enabled ?: return@Scaffold
        Column(
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(24.dp),
        ) {
            Text(stringResource(if (isOn) Res.string.lock_on_body else Res.string.lock_off_body))
            if (isOn && !form.isChangingPin) {
                // Once set, the PIN stays out of sight until it's being changed.
                if (form.isSaved) Text(stringResource(Res.string.lock_pin_saved), color = MaterialTheme.colorScheme.primary)
                Button(onClick = viewModel::startChangingPin) { Text(stringResource(Res.string.lock_change_pin)) }
                OutlinedButton(onClick = viewModel::askToTurnOff) { Text(stringResource(Res.string.lock_turn_off)) }
                return@Column
            }
            PinField(form.newPin, viewModel::updateNewPin, stringResource(Res.string.lock_new_pin), form.problem == Problem.TooShort)
            PinField(form.repeatPin, viewModel::updateRepeatPin, stringResource(Res.string.lock_repeat_pin), form.problem == Problem.Mismatch)
            when (form.problem) {
                Problem.TooShort -> ProblemText(stringResource(Res.string.lock_pin_too_short))
                Problem.Mismatch -> ProblemText(stringResource(Res.string.lock_pin_mismatch))
                Problem.NotSaved -> ProblemText(stringResource(Res.string.lock_not_saved))
                else -> Unit
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = viewModel::savePin, enabled = form.newPin.isNotEmpty()) {
                    Text(stringResource(if (isOn) Res.string.lock_save_pin else Res.string.lock_turn_on))
                }
                if (isOn) OutlinedButton(onClick = viewModel::cancelChangingPin) { Text(stringResource(CoreRes.string.cancel)) }
            }
        }
    }

    if (form.isTurningOff) {
        AlertDialog(
            onDismissRequest = viewModel::cancelTurnOff,
            title = { Text(stringResource(Res.string.lock_turn_off)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PinField(form.currentPin, viewModel::updateCurrentPin, stringResource(Res.string.lock_current_pin), form.problem == Problem.WrongPin)
                    if (form.problem == Problem.WrongPin) ProblemText(stringResource(Res.string.lock_wrong_pin_plain))
                    if (form.problem == Problem.NotSaved) ProblemText(stringResource(Res.string.lock_not_saved))
                }
            },
            confirmButton = {
                TextButton(onClick = viewModel::turnOff, enabled = form.currentPin.isNotEmpty()) { Text(stringResource(Res.string.lock_turn_off)) }
            },
            dismissButton = { TextButton(onClick = viewModel::cancelTurnOff) { Text(stringResource(CoreRes.string.cancel)) } },
        )
    }
}

@Composable
private fun PinField(value: String, onValueChange: (String) -> Unit, label: String, isError: Boolean) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.widthIn(max = 320.dp).fillMaxWidth(),
    )
}
