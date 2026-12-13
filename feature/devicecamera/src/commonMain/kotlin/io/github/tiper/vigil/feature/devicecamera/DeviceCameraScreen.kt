package io.github.tiper.vigil.feature.devicecamera

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.cancel
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DEVICE_CAMERA_PORT
import io.github.tiper.vigil.domain.model.DeviceCameraFailure
import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.DeviceCameraSettings
import io.github.tiper.vigil.domain.model.DeviceCameraStatus
import io.github.tiper.vigil.domain.model.MIN_PASSWORD_LENGTH
import io.github.tiper.vigil.feature.devicecamera.resources.Res
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_address
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_back
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_come_back
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_come_back_allow
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_come_back_body
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_come_back_not_allowed
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_front
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_hide_password
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_intro
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_invalid_sign_in
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_keep_running
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_keep_running_allow
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_lens
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_maker_list
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_maker_list_done
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_maker_list_open
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_needs_opening
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_new_password
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_new_password_body
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_mode
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_mode_value
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_night
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_night_body
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_night_mono
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_night_mono_body
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_no_microphone
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_no_network
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_no_permission
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_nobody
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_open_settings
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_password
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_picture_hint
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_port_in_use
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_save
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_section_picture
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_section_viewers
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_show_password
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_sound
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_sound_body
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_starting
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_streaming
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_title
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_unavailable
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_use
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_username
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_viewers
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_viewers_hint
import io.github.tiper.vigil.ui.components.BackTopBar
import io.github.tiper.vigil.ui.components.ConfirmDialog
import io.github.tiper.vigil.ui.components.ProblemText
import io.github.tiper.vigil.ui.components.SectionHeader
import io.github.tiper.vigil.ui.components.SwitchRow
import io.github.tiper.vigil.ui.devicecamera.DeviceCameraAccess
import io.github.tiper.vigil.ui.devicecamera.KeepRunning
import io.github.tiper.vigil.ui.devicecamera.rememberDeviceCameraAccess
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.notifications.rememberNotificationAccess
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** Turns this device into a camera for the local network, and says where its stream is. */
@Composable
fun DeviceCameraScreen(onBack: () -> Unit, viewModel: DeviceCameraViewModel = metroViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val invalidSignIn by viewModel.invalidSignIn.collectAsStateWithLifecycle()
    val access = rememberDeviceCameraAccess()
    val notifications = rememberNotificationAccess()
    var cameraRefused by remember { mutableStateOf(false) }
    var microphoneRefused by remember { mutableStateOf(false) }

    Scaffold(topBar = { BackTopBar(stringResource(Res.string.device_camera_title), onBack) }) { padding ->
        val loaded = state ?: return@Scaffold
        val settings = loaded.settings
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(16.dp),
            ) {
                Hint(stringResource(Res.string.device_camera_intro))
                SwitchRow(
                    stringResource(Res.string.device_camera_use),
                    checked = settings.enabled,
                    enabled = access != null,
                    onCheckedChange = { on ->
                        if (!on) return@SwitchRow viewModel.enable(false)
                        access?.requestCamera?.invoke { allowed ->
                            cameraRefused = !allowed
                            if (allowed) {
                                // The notification is how the user sees, and stops, a camera that's on.
                                notifications.request()
                                viewModel.enable(true)
                            }
                        }
                    },
                )
                if (cameraRefused && !settings.enabled) Refused(stringResource(Res.string.device_camera_no_permission), access)
                if (settings.enabled) Status(loaded.status, access)
                access?.keepRunning?.let { KeepRunning(it, settings.enabled, settings.makerListChecked, viewModel::makerListChecked) }
                access?.let { ComeBack(it, settings.comeBack, viewModel::comeBack) }

                SectionHeader(stringResource(Res.string.device_camera_section_picture), Modifier.padding(top = 20.dp))
                Choice(stringResource(Res.string.device_camera_lens), DeviceCameraLens.entries, settings.lens, viewModel::lens) {
                    stringResource(if (it == DeviceCameraLens.Back) Res.string.device_camera_back else Res.string.device_camera_front)
                }
                // What the lens can do is only known while it streams; till then, what was asked of it.
                val streaming = loaded.status as? DeviceCameraStatus.Streaming
                val modes = streaming?.modes?.takeIf { it.isNotEmpty() } ?: listOf(settings.mode)
                Choice(stringResource(Res.string.device_camera_mode), modes, streaming?.mode ?: settings.mode, viewModel::mode) {
                    stringResource(Res.string.device_camera_mode_value, it.sizeName, it.frameRate)
                }
                Hint(stringResource(Res.string.device_camera_picture_hint))
                SwitchRow(
                    stringResource(Res.string.device_camera_night),
                    body = stringResource(Res.string.device_camera_night_body),
                    checked = settings.night,
                    onCheckedChange = viewModel::night,
                )
                SwitchRow(
                    stringResource(Res.string.device_camera_night_mono),
                    body = stringResource(Res.string.device_camera_night_mono_body),
                    checked = settings.nightMono,
                    onCheckedChange = viewModel::nightMono,
                )
                SwitchRow(
                    stringResource(Res.string.device_camera_sound),
                    body = stringResource(Res.string.device_camera_sound_body),
                    checked = settings.sound,
                    enabled = access != null,
                    onCheckedChange = { on ->
                        if (!on) return@SwitchRow viewModel.sound(false)
                        access?.requestMicrophone?.invoke { allowed ->
                            microphoneRefused = !allowed
                            if (allowed) viewModel.sound(true)
                        }
                    },
                )
                if (microphoneRefused && !settings.sound) Refused(stringResource(Res.string.device_camera_no_microphone), access)

                SectionHeader(stringResource(Res.string.device_camera_section_viewers), Modifier.padding(top = 20.dp))
                Hint(stringResource(Res.string.device_camera_viewers_hint))
                // Typed over again from whatever is kept, such as a new password.
                SignIn(settings.credentials, invalidSignIn, viewModel::signIn, viewModel::newPassword)
            }
        }
    }
}

@Composable
private fun Status(status: DeviceCameraStatus, access: DeviceCameraAccess?) {
    when (status) {
        DeviceCameraStatus.Off, DeviceCameraStatus.Starting -> Hint(stringResource(Res.string.device_camera_starting))
        is DeviceCameraStatus.Streaming -> {
            val watching = if (status.viewers == 0) {
                stringResource(Res.string.device_camera_nobody)
            } else {
                pluralStringResource(Res.plurals.device_camera_viewers, status.viewers, status.viewers)
            }
            Text(
                stringResource(Res.string.device_camera_streaming, status.mode.width, status.mode.height, status.mode.frameRate) + " · " + watching,
                color = MaterialTheme.colorScheme.primary,
            )
            val address = status.address
            if (address == null) {
                ProblemText(stringResource(Res.string.device_camera_no_network))
            } else {
                Text(stringResource(Res.string.device_camera_address), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectionContainer { Text(address, style = MaterialTheme.typography.titleMedium) }
            }
        }
        is DeviceCameraStatus.Failed -> when (status.reason) {
            DeviceCameraFailure.NoPermission -> Refused(stringResource(Res.string.device_camera_no_permission), access)
            DeviceCameraFailure.CameraUnavailable -> ProblemText(stringResource(Res.string.device_camera_unavailable))
            DeviceCameraFailure.NeedsOpening -> ProblemText(stringResource(Res.string.device_camera_needs_opening))
            DeviceCameraFailure.PortInUse -> ProblemText(stringResource(Res.string.device_camera_port_in_use, DEVICE_CAMERA_PORT))
        }
    }
}

/** Something the user said no to, with the way to the system's settings, where that's undone. */
@Composable
private fun Refused(message: String, access: DeviceCameraAccess?) {
    ProblemText(message)
    access?.let { OutlinedButton(onClick = it.openSettings) { Text(stringResource(Res.string.device_camera_open_settings)) } }
}

/**
 * Whether the camera comes back by itself after the platform restarted Vigil in the background,
 * with the way to the system's switch it needs while that's off. Only where the platform keeps the
 * camera from Vigil until it's opened.
 */
@Composable
private fun ComeBack(access: DeviceCameraAccess, on: Boolean, onChange: (Boolean) -> Unit) {
    val reopening = access.reopening ?: return
    val allowed = rememberAskedOnResume(reopening.allowed)
    SwitchRow(
        stringResource(Res.string.device_camera_come_back),
        body = stringResource(Res.string.device_camera_come_back_body),
        checked = on,
        onCheckedChange = { checked ->
            onChange(checked)
            if (checked && !allowed) reopening.allow()
        },
    )
    if (on && !allowed) {
        ProblemText(stringResource(Res.string.device_camera_come_back_not_allowed))
        OutlinedButton(onClick = reopening.allow) { Text(stringResource(Res.string.device_camera_come_back_allow)) }
    }
}

/**
 * The asks to let Vigil run in the background while the camera is on, since a phone that pauses it
 * with the screen off leaves viewers connected to nothing.
 */
@Composable
private fun KeepRunning(keepRunning: KeepRunning, cameraOn: Boolean, makerListChecked: Boolean, onMakerListChecked: () -> Unit) {
    val batteryAllowed = rememberAskedOnResume(keepRunning.allowed)
    val openMakerList = keepRunning.openMakerList
    val prompts = KeepRunningPrompts.of(cameraOn, batteryAllowed, openMakerList != null, makerListChecked)
    if (prompts.battery) {
        ProblemText(stringResource(Res.string.device_camera_keep_running))
        OutlinedButton(onClick = keepRunning.allow) { Text(stringResource(Res.string.device_camera_keep_running_allow)) }
    }
    if (prompts.makerList && openMakerList != null) {
        Hint(stringResource(Res.string.device_camera_maker_list))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = openMakerList) { Text(stringResource(Res.string.device_camera_maker_list_open)) }
            TextButton(onClick = onMakerListChecked) { Text(stringResource(Res.string.device_camera_maker_list_done)) }
        }
    }
}

/** What [ask] says now, asked again on coming back, as from the system's settings. */
@Composable
private fun rememberAskedOnResume(ask: () -> Boolean): Boolean {
    var answer by remember { mutableStateOf(ask()) }
    LifecycleResumeEffect(Unit) {
        answer = ask()
        onPauseOrDispose {}
    }
    return answer
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choice(title: String, options: List<T>, selected: T, onSelect: (T) -> Unit, label: @Composable (T) -> String) {
    Column {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { option ->
                FilterChip(selected = option == selected, onClick = { onSelect(option) }, label = { Text(label(option)) })
            }
        }
    }
}

@Composable
private fun SignIn(kept: Credentials, invalid: Boolean, onSave: (String, String) -> Unit, onNewPassword: () -> Unit) {
    var username by rememberSaveable(kept.username) { mutableStateOf(kept.username) }
    var password by rememberSaveable(kept.password) { mutableStateOf(kept.password) }
    var shown by rememberSaveable { mutableStateOf(false) }
    var confirmNew by remember { mutableStateOf(false) }

    OutlinedTextField(
        value = username,
        onValueChange = { username = it },
        label = { Text(stringResource(Res.string.device_camera_username)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )
    OutlinedTextField(
        value = password,
        onValueChange = { password = it },
        label = { Text(stringResource(Res.string.device_camera_password)) },
        singleLine = true,
        isError = invalid,
        visualTransformation = if (shown) VisualTransformation.None else PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
        trailingIcon = {
            IconButton(onClick = { shown = !shown }) {
                Icon(
                    if (shown) VigilIcons.VisibilityOff else VigilIcons.Visibility,
                    contentDescription = stringResource(if (shown) Res.string.device_camera_hide_password else Res.string.device_camera_show_password),
                )
            }
        },
        modifier = Modifier.fillMaxWidth(),
    )
    if (invalid) ProblemText(stringResource(Res.string.device_camera_invalid_sign_in, MIN_PASSWORD_LENGTH))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { onSave(username, password) }, enabled = username != kept.username || password != kept.password) {
            Text(stringResource(Res.string.device_camera_save))
        }
        OutlinedButton(onClick = { confirmNew = true }) { Text(stringResource(Res.string.device_camera_new_password)) }
    }

    if (confirmNew) {
        ConfirmDialog(
            title = stringResource(Res.string.device_camera_new_password),
            body = stringResource(Res.string.device_camera_new_password_body),
            confirm = stringResource(Res.string.device_camera_new_password),
            dismiss = stringResource(CoreRes.string.cancel),
            onConfirm = {
                confirmNew = false
                onNewPassword()
            },
            onDismiss = { confirmNew = false },
        )
    }
}
