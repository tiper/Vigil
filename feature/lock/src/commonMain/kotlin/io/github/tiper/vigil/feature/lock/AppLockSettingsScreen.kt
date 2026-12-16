package io.github.tiper.vigil.feature.lock

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.ImeAction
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
import io.github.tiper.vigil.feature.lock.resources.lock_not_saved
import io.github.tiper.vigil.feature.lock.resources.lock_off_body
import io.github.tiper.vigil.feature.lock.resources.lock_off_body_apple
import io.github.tiper.vigil.feature.lock.resources.lock_off_body_device
import io.github.tiper.vigil.feature.lock.resources.lock_on_body
import io.github.tiper.vigil.feature.lock.resources.lock_on_body_apple
import io.github.tiper.vigil.feature.lock.resources.lock_on_body_device
import io.github.tiper.vigil.feature.lock.resources.lock_pin_mismatch
import io.github.tiper.vigil.feature.lock.resources.lock_pin_saved
import io.github.tiper.vigil.feature.lock.resources.lock_pin_too_short
import io.github.tiper.vigil.feature.lock.resources.lock_repeat_pin
import io.github.tiper.vigil.feature.lock.resources.lock_save_pin
import io.github.tiper.vigil.feature.lock.resources.lock_settings_title
import io.github.tiper.vigil.feature.lock.resources.lock_turn_off
import io.github.tiper.vigil.feature.lock.resources.lock_turn_off_short
import io.github.tiper.vigil.feature.lock.resources.lock_turn_on
import io.github.tiper.vigil.feature.lock.resources.lock_use_device
import io.github.tiper.vigil.feature.lock.resources.lock_use_device_apple
import io.github.tiper.vigil.ui.components.BackTopBar
import io.github.tiper.vigil.ui.components.FieldDialog
import io.github.tiper.vigil.ui.components.Hint
import io.github.tiper.vigil.ui.components.MainButton
import io.github.tiper.vigil.ui.components.ProblemText
import io.github.tiper.vigil.ui.components.SCREEN_MARGIN
import io.github.tiper.vigil.ui.focus.verticalScrollKeepingFocus
import io.github.tiper.vigil.ui.lock.rememberDeviceUnlock
import io.github.tiper.vigil.ui.theme.isApplePhone
import org.jetbrains.compose.resources.stringResource

@Composable
fun AppLockSettingsScreen(onBack: () -> Unit, viewModel: AppLockSettingsViewModel = metroViewModel()) {
    val enabled by viewModel.isEnabled.collectAsStateWithLifecycle()
    val form by viewModel.form.collectAsStateWithLifecycle()
    val scroll = rememberScrollState()
    val deviceUnlock = rememberDeviceUnlock(stringResource(Res.string.lock_change_pin))
    Scaffold(
        topBar = {
            BackTopBar(stringResource(Res.string.lock_settings_title), onBack)
        },
    ) { padding ->
        val isOn = enabled ?: return@Scaffold
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                verticalArrangement = Arrangement.spacedBy(16.dp),
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().verticalScrollKeepingFocus(scroll).padding(SCREEN_MARGIN),
            ) {
                Hint(
                    stringResource(
                        when {
                            isApplePhone -> if (isOn) Res.string.lock_on_body_apple else Res.string.lock_off_body_apple
                            deviceUnlock != null -> if (isOn) Res.string.lock_on_body_device else Res.string.lock_off_body_device
                            else -> if (isOn) Res.string.lock_on_body else Res.string.lock_off_body
                        },
                    ),
                )
                if (isOn && !form.isChangingPin) {
                    // Once set, the PIN stays out of sight until it's being changed.
                    if (form.isSaved) Text(stringResource(Res.string.lock_pin_saved), color = MaterialTheme.colorScheme.primary)
                    MainButton(onClick = viewModel::startChangingPin) { Text(stringResource(Res.string.lock_change_pin)) }
                    OutlinedButton(onClick = viewModel::askToTurnOff) { Text(stringResource(Res.string.lock_turn_off)) }
                    return@Column
                }
                val asksForCurrent = isOn && !form.isConfirmedByDevice
                val canSave = form.newPin.isNotEmpty() && (!asksForCurrent || form.currentPin.isNotEmpty())
                if (asksForCurrent) {
                    CurrentPin(form, viewModel::updateCurrentPin)
                    deviceUnlock?.let { confirm ->
                        TextButton(onClick = { confirm { ok -> if (ok) viewModel.confirmedByDevice() } }) {
                            Text(stringResource(if (isApplePhone) Res.string.lock_use_device_apple else Res.string.lock_use_device))
                        }
                    }
                }
                PinField(form.newPin, viewModel::updateNewPin, stringResource(Res.string.lock_new_pin), form.problem == Problem.TooShort)
                PinField(form.repeatPin, viewModel::updateRepeatPin, stringResource(Res.string.lock_repeat_pin), form.problem == Problem.Mismatch, onDone = { if (canSave) viewModel.savePin() })
                when (form.problem) {
                    Problem.TooShort -> ProblemText(stringResource(Res.string.lock_pin_too_short))
                    Problem.Mismatch -> ProblemText(stringResource(Res.string.lock_pin_mismatch))
                    Problem.NotSaved -> ProblemText(stringResource(Res.string.lock_not_saved))
                    else -> Unit
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MainButton(onClick = viewModel::savePin, enabled = canSave) {
                        Text(stringResource(if (isOn) Res.string.lock_save_pin else Res.string.lock_turn_on))
                    }
                    if (isOn) OutlinedButton(onClick = viewModel::cancelChangingPin) { Text(stringResource(CoreRes.string.cancel)) }
                }
            }
        }
    }

    if (form.isTurningOff) {
        FieldDialog(
            title = stringResource(Res.string.lock_turn_off),
            onDismiss = viewModel::cancelTurnOff,
            confirm = {
                TextButton(onClick = viewModel::turnOff, enabled = form.currentPin.isNotEmpty()) { Text(stringResource(Res.string.lock_turn_off_short)) }
            },
        ) { focus ->
            CurrentPin(form, viewModel::updateCurrentPin, Modifier.focusRequester(focus), onDone = { if (form.currentPin.isNotEmpty()) viewModel.turnOff() })
            if (form.problem == Problem.NotSaved) ProblemText(stringResource(Res.string.lock_not_saved))
        }
    }
}

@Composable
private fun CurrentPin(form: AppLockSettingsViewModel.Form, onValueChange: (String) -> Unit, modifier: Modifier = Modifier, onDone: (() -> Unit)? = null) {
    PinField(form.currentPin, onValueChange, stringResource(Res.string.lock_current_pin), form.refusal != null, modifier, onDone)
    form.refusal?.let { ProblemText(problemText(it)) }
}

@Composable
private fun PinField(value: String, onValueChange: (String) -> Unit, label: String, isError: Boolean, modifier: Modifier = Modifier, onDone: (() -> Unit)? = null) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        isError = isError,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword, imeAction = if (onDone != null) ImeAction.Done else ImeAction.Next),
        keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
        modifier = modifier.widthIn(max = 320.dp).fillMaxWidth(),
    )
}
