package io.github.tiper.vigil.feature.devicecamera

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.cancel
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DEVICE_CAMERA_PORT
import io.github.tiper.vigil.domain.model.DeviceCameraFailure
import io.github.tiper.vigil.domain.model.DeviceCameraInterruption
import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.DeviceCameraSettings
import io.github.tiper.vigil.domain.model.DeviceCameraStatus
import io.github.tiper.vigil.domain.model.MIN_PASSWORD_LENGTH
import io.github.tiper.vigil.feature.devicecamera.resources.Res
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_address
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_app_launch
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_back
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_charger
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_charger_missing
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_check_done
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_check_missing
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_closed
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_closed_body
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_come_back
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_come_back_allow
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_come_back_body
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_come_back_not_allowed
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_front
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_hide_password
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_interruption_seen
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_intro
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_invalid_sign_in
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_keep_running
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_keep_running_allow
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_keep_running_title
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_lens
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_maker_list
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_maker_list_open
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_maker_list_title
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_mode
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_mode_value
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_needs_opening
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_new_password
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_new_password_body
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
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_paused
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_paused_body
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_picture_hint
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_port_in_use
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_ready
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_save
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_section_checklist
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_section_picture
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_section_viewers
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_sees
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_sees_nothing
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_show_password
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_sound
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_sound_body
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_starting
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_title
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_to_do
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_unavailable
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_use
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_username
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_viewers
import io.github.tiper.vigil.feature.devicecamera.resources.device_camera_viewers_hint
import io.github.tiper.vigil.feature.devicecamera.resources.setting_not_saved
import io.github.tiper.vigil.ui.components.BackTopBar
import io.github.tiper.vigil.ui.components.ConfirmDialog
import io.github.tiper.vigil.ui.components.Fold
import io.github.tiper.vigil.ui.components.Hint
import io.github.tiper.vigil.ui.components.MainButton
import io.github.tiper.vigil.ui.components.ProblemText
import io.github.tiper.vigil.ui.components.SCREEN_MARGIN
import io.github.tiper.vigil.ui.components.SwitchRow
import io.github.tiper.vigil.ui.devicecamera.DeviceCameraAccess
import io.github.tiper.vigil.ui.devicecamera.KeepRunning
import io.github.tiper.vigil.ui.devicecamera.MakerList
import io.github.tiper.vigil.ui.devicecamera.Reopening
import io.github.tiper.vigil.ui.devicecamera.rememberDeviceCameraAccess
import io.github.tiper.vigil.ui.feed.JpegImage
import io.github.tiper.vigil.ui.focus.focusHighlight
import io.github.tiper.vigil.ui.focus.verticalScrollKeepingFocus
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.notifications.rememberNotificationAccess
import io.github.tiper.vigil.ui.theme.VigilColors
import io.github.tiper.vigil.ui.time.formatClockTime
import io.github.tiper.vigil.ui.time.uses24HourClock
import io.github.tiper.vigil.ui.window.clearOfBanner
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import org.jetbrains.compose.resources.getString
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

    val snackbar = remember { SnackbarHostState() }
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(viewModel) {
        viewModel.notSaved.collectLatest {
            haptics.performHapticFeedback(HapticFeedbackType.Reject)
            snackbar.showSnackbar(getString(Res.string.setting_not_saved))
        }
    }

    val scroll = rememberScrollState()
    Scaffold(
        topBar = { BackTopBar(stringResource(Res.string.device_camera_title), onBack) },
        snackbarHost = { SnackbarHost(snackbar, Modifier.clearOfBanner()) },
    ) { padding ->
        val loaded = state ?: return@Scaffold
        val settings = loaded.settings
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding().verticalScrollKeepingFocus(scroll),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(SCREEN_MARGIN),
            ) {
                // Said once: a camera that's on shows what it's for.
                if (!settings.enabled) Hint(stringResource(Res.string.device_camera_intro))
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
                if (settings.enabled) {
                    if (loaded.status is DeviceCameraStatus.Streaming) WhatItSees(viewModel, settings.lens)
                    Status(loaded.status, access)
                }
                Choice(stringResource(Res.string.device_camera_lens), DeviceCameraLens.entries, settings.lens, viewModel::lens) {
                    stringResource(if (it == DeviceCameraLens.Back) Res.string.device_camera_back else Res.string.device_camera_front)
                }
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
                val keepRunning = access?.keepRunning
                if (settings.enabled && keepRunning != null) {
                    Checklist(keepRunning, access.reopening, settings, viewModel::interruptionSeen, viewModel::makerListChecked, viewModel::comeBack)
                }
                Part(stringResource(Res.string.device_camera_section_picture), settings.mode.sizeName) {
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
                }
                // A sign-in that won't do has to be seen to be put right.
                Part(stringResource(Res.string.device_camera_section_viewers), summary = null, startsOpen = invalidSignIn) {
                    Hint(stringResource(Res.string.device_camera_viewers_hint))
                    (loaded.status as? DeviceCameraStatus.Streaming)?.address?.let { address ->
                        Column {
                            Text(stringResource(Res.string.device_camera_address), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            SelectionContainer { Text(address, style = MaterialTheme.typography.titleMedium) }
                        }
                    }
                    // Typed over again from whatever is kept, such as a new password.
                    SignIn(settings.credentials, invalidSignIn, viewModel::signIn, viewModel::newPassword)
                }
            }
        }
    }
}

/** Settings few need, under their name. */
@Composable
private fun Part(title: String, summary: String?, startsOpen: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable { mutableStateOf(startsOpen) }
    Column {
        Fold(title, summary, open, onOpenChange = { open = it }, content = content)
    }
}

/**
 * What viewers get, to aim the device by: whoever stands it on a shelf can't see through its lens.
 * A picture every little while, which keeps the camera awake only for as long as this is in sight.
 */
@Composable
private fun WhatItSees(viewModel: DeviceCameraViewModel, lens: DeviceCameraLens) {
    val orientation by viewModel.orientation.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var asked by remember(lens) { mutableStateOf(false) }
    var inView by remember { mutableStateOf(false) }
    val jpeg by produceState<ByteArray?>(null, lens, lifecycle) {
        value = null
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            snapshotFlow { inView }.collectLatest { visible ->
                while (visible) {
                    // One that fails leaves the last one up.
                    viewModel.picture()?.let { value = it }
                    asked = true
                    delay(LOOK_EVERY)
                }
            }
        }
    }
    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier.onVisibilityChanged { inView = it }.fillMaxWidth().aspectRatio(4f / 3).clip(MaterialTheme.shapes.medium).background(Color.Black),
    ) {
        when {
            jpeg != null -> JpegImage(jpeg, stringResource(Res.string.device_camera_sees), Modifier.fillMaxSize(), ContentScale.Fit, orientation)
            asked -> Text(
                stringResource(Res.string.device_camera_sees_nothing),
                color = Color.White,
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(24.dp),
            )
            else -> CircularProgressIndicator()
        }
    }
}

private val LOOK_EVERY = 1.seconds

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
            if (status.address == null) ProblemText(stringResource(Res.string.device_camera_no_network)) else Hint(watching)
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
 * What keeps this device working as a camera that only the user can do, ticked where it's done. A phone
 * that pauses Vigil with the screen off leaves viewers connected to nothing.
 */
@Composable
private fun Checklist(
    keepRunning: KeepRunning,
    reopening: Reopening?,
    settings: DeviceCameraSettings,
    onInterruptionSeen: () -> Unit,
    onMakerListChecked: (Boolean) -> Unit,
    onComeBack: (Boolean) -> Unit,
) {
    settings.interruption?.let { Interruption(it, keepRunning.makerList, onInterruptionSeen) }

    // Not missing until the system has answered.
    val onCharger by keepRunning.onCharger.collectAsStateWithLifecycle(initialValue = true)
    val batteryAllowed = rememberAskedOnResume(keepRunning.allowed)
    val comesBack = reopening == null || rememberAskedOnResume(reopening.allowed) || !settings.comeBack
    val toDo = listOf(onCharger, batteryAllowed, keepRunning.makerList == null || settings.makerListChecked, comesBack).count { !it }
    Part(
        stringResource(Res.string.device_camera_section_checklist),
        summary = if (toDo == 0) stringResource(Res.string.device_camera_ready) else pluralStringResource(Res.plurals.device_camera_to_do, toDo, toDo),
        startsOpen = toDo > 0,
    ) {
        Check(
            stringResource(Res.string.device_camera_charger),
            done = onCharger,
            body = if (onCharger) null else stringResource(Res.string.device_camera_charger_missing),
        )

        Check(
            stringResource(Res.string.device_camera_keep_running_title),
            done = batteryAllowed,
            body = if (batteryAllowed) null else stringResource(Res.string.device_camera_keep_running),
            action = if (batteryAllowed) null else {
                { OutlinedButton(onClick = keepRunning.allow) { Text(stringResource(Res.string.device_camera_keep_running_allow)) } }
            },
        )

        keepRunning.makerList?.let { list ->
            // What to do stays once it's ticked: only the user can check it, should the phone still pause Vigil.
            Check(
                stringResource(Res.string.device_camera_maker_list_title),
                done = settings.makerListChecked,
                body = stringResource(if (list.isAppLaunch) Res.string.device_camera_app_launch else Res.string.device_camera_maker_list),
                onDoneChange = onMakerListChecked,
            ) {
                OutlinedButton(onClick = list.open) { Text(stringResource(Res.string.device_camera_maker_list_open)) }
            }
        }

        reopening?.let { ComeBack(it, settings.comeBack, onComeBack) }
    }
}

/** What stopped the camera while it was on, which says that something below is still missing. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Interruption(interruption: DeviceCameraInterruption, makerList: MakerList?, onSeen: () -> Unit) {
    val paused = interruption.kind == DeviceCameraInterruption.Kind.Paused
    Check(
        stringResource(if (paused) Res.string.device_camera_paused else Res.string.device_camera_closed, formatClockTime(interruption.at, uses24HourClock())),
        done = false,
        body = stringResource(if (paused) Res.string.device_camera_paused_body else Res.string.device_camera_closed_body),
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            makerList?.let { MainButton(onClick = it.open) { Text(stringResource(Res.string.device_camera_maker_list_open)) } }
            OutlinedButton(onClick = onSeen) { Text(stringResource(Res.string.device_camera_interruption_seen)) }
        }
    }
}

/**
 * Whether the camera comes back by itself after the platform restarted Vigil in the background,
 * with the way to the system's switch it needs while that's off. Only where the platform keeps the
 * camera from Vigil until it's opened.
 */
@Composable
private fun ComeBack(reopening: Reopening, on: Boolean, onChange: (Boolean) -> Unit) {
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
 * One thing to do and whether it's [done], read out together; the [action] that does it comes after.
 * Vigil ticks it, or the user does where there's an [onDoneChange].
 */
@Composable
private fun Check(
    title: String,
    done: Boolean,
    body: String?,
    onDoneChange: ((Boolean) -> Unit)? = null,
    action: (@Composable () -> Unit)? = null,
) {
    val state = stringResource(if (done) Res.string.device_camera_check_done else Res.string.device_camera_check_missing)
    val row = if (onDoneChange == null) {
        Modifier.semantics(mergeDescendants = true) { stateDescription = state }
    } else {
        Modifier.focusHighlight().toggleable(value = done, role = Role.Checkbox, onValueChange = onDoneChange)
    }
    Column {
        Row(horizontalArrangement = Arrangement.spacedBy(CHECK_GAP), modifier = row.fillMaxWidth().padding(vertical = 4.dp)) {
            when {
                onDoneChange != null -> Checkbox(checked = done, onCheckedChange = null, modifier = Modifier.size(CHECK_SIZE))
                done -> Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = VigilColors.Live)
                else -> Icon(Icons.Filled.Warning, contentDescription = null, tint = MaterialTheme.colorScheme.error)
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.bodyLarge)
                body?.let { Hint(it) }
            }
        }
        action?.let { Box(Modifier.padding(start = CHECK_SIZE + CHECK_GAP)) { it() } }
    }
}

private val CHECK_SIZE = 24.dp
private val CHECK_GAP = 12.dp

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
        MainButton(onClick = { onSave(username, password) }, enabled = username != kept.username || password != kept.password) {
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
