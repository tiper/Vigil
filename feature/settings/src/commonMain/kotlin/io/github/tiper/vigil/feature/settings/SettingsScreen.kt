package io.github.tiper.vigil.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.metroViewModel
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.alerts_while_open
import io.github.tiper.vigil.core.ui.resources.cancel
import io.github.tiper.vigil.core.ui.resources.footage_not_deleted
import io.github.tiper.vigil.core.ui.resources.show_stream_stats
import io.github.tiper.vigil.domain.diagnostics.copiedLog
import io.github.tiper.vigil.domain.repository.InvalidBackupException
import io.github.tiper.vigil.feature.settings.resources.Res
import io.github.tiper.vigil.feature.settings.resources.about_body
import io.github.tiper.vigil.feature.settings.resources.about_version
import io.github.tiper.vigil.feature.settings.resources.app_lock
import io.github.tiper.vigil.feature.settings.resources.app_lock_body
import io.github.tiper.vigil.feature.settings.resources.app_lock_on
import io.github.tiper.vigil.feature.settings.resources.camera_list_invalid
import io.github.tiper.vigil.feature.settings.resources.camera_list_not_saved
import io.github.tiper.vigil.feature.settings.resources.camera_list_saved
import io.github.tiper.vigil.feature.settings.resources.cameras_imported
import io.github.tiper.vigil.feature.settings.resources.cameras_not_imported
import io.github.tiper.vigil.feature.settings.resources.copy_log
import io.github.tiper.vigil.feature.settings.resources.device_camera
import io.github.tiper.vigil.feature.settings.resources.device_camera_body
import io.github.tiper.vigil.feature.settings.resources.export
import io.github.tiper.vigil.feature.settings.resources.export_cameras
import io.github.tiper.vigil.feature.settings.resources.export_cameras_body
import io.github.tiper.vigil.feature.settings.resources.footage_deleted
import io.github.tiper.vigil.feature.settings.resources.import_action
import io.github.tiper.vigil.feature.settings.resources.import_cameras
import io.github.tiper.vigil.feature.settings.resources.import_cameras_body
import io.github.tiper.vigil.feature.settings.resources.log_copied
import io.github.tiper.vigil.feature.settings.resources.section_about
import io.github.tiper.vigil.feature.settings.resources.section_advanced
import io.github.tiper.vigil.feature.settings.resources.section_alerts
import io.github.tiper.vigil.feature.settings.resources.section_cameras
import io.github.tiper.vigil.feature.settings.resources.section_privacy
import io.github.tiper.vigil.feature.settings.resources.section_recordings
import io.github.tiper.vigil.feature.settings.resources.setting_not_saved
import io.github.tiper.vigil.feature.settings.resources.settings
import io.github.tiper.vigil.feature.settings.resources.show_stream_stats_body
import io.github.tiper.vigil.feature.settings.resources.sync
import io.github.tiper.vigil.feature.settings.resources.sync_body
import io.github.tiper.vigil.feature.settings.resources.watch_in_background
import io.github.tiper.vigil.feature.settings.resources.watch_in_background_body
import io.github.tiper.vigil.ui.about.appVersion
import io.github.tiper.vigil.ui.components.ActionRow
import io.github.tiper.vigil.ui.components.BackTopBar
import io.github.tiper.vigil.ui.components.ConfirmDialog
import io.github.tiper.vigil.ui.components.Hint
import io.github.tiper.vigil.ui.components.SCREEN_MARGIN
import io.github.tiper.vigil.ui.components.SectionHeader
import io.github.tiper.vigil.ui.components.SwitchRow
import io.github.tiper.vigil.ui.devicecamera.rememberDeviceCameraAccess
import io.github.tiper.vigil.ui.files.rememberOpenTextFile
import io.github.tiper.vigil.ui.files.rememberSaveTextFile
import io.github.tiper.vigil.ui.notifications.NotificationsOffRow
import io.github.tiper.vigil.ui.notifications.alertsStopWhenLeft
import io.github.tiper.vigil.ui.notifications.canWatchInBackground
import io.github.tiper.vigil.ui.notifications.rememberNotificationAccess
import io.github.tiper.vigil.ui.platform.canSync
import io.github.tiper.vigil.ui.window.clearOfBanner
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getPluralString
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

@Composable
fun SettingsScreen(
    onOpenSync: () -> Unit,
    onOpenAppLock: () -> Unit,
    onOpenDeviceCamera: () -> Unit,
    /** `null` where Settings is one of the tabs. */
    onBack: (() -> Unit)?,
    viewModel: SettingsViewModel = metroViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val saved = stringResource(Res.string.camera_list_saved)
    val notSaved = stringResource(Res.string.camera_list_not_saved)
    val notAList = stringResource(Res.string.camera_list_invalid)
    val notImported = stringResource(Res.string.cameras_not_imported)
    val haptics = LocalHapticFeedback.current
    LaunchedEffect(viewModel) {
        viewModel.notSaved.collectLatest {
            haptics.performHapticFeedback(HapticFeedbackType.Reject)
            snackbar.showSnackbar(getString(Res.string.setting_not_saved))
        }
    }
    val save = rememberSaveTextFile { ok -> scope.launch { snackbar.showSnackbar(if (ok) saved else notSaved) } }
    val open = rememberOpenTextFile { text ->
        if (text == null) return@rememberOpenTextFile
        scope.launch {
            val message = viewModel.restore(text).fold(
                onSuccess = { count -> getPluralString(Res.plurals.cameras_imported, count, count) },
                onFailure = { if (it is InvalidBackupException) notAList else notImported },
            )
            snackbar.showSnackbar(message)
        }
    }
    val pickBackup: () -> Unit = { if (!open()) scope.launch { snackbar.showSnackbar(notImported) } }
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val logCopied = stringResource(Res.string.log_copied)
    val version = appVersion()
    var confirmExport by remember { mutableStateOf(false) }
    var confirmImport by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            BackTopBar(stringResource(Res.string.settings), onBack)
        },
        snackbarHost = { SnackbarHost(snackbar, Modifier.clearOfBanner()) },
    ) { padding ->
        if (state.isLoading) return@Scaffold
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(SCREEN_MARGIN),
            ) {
                SectionHeader(stringResource(Res.string.section_cameras))
                if (canSync) {
                    ActionRow(
                        stringResource(Res.string.sync),
                        body = stringResource(Res.string.sync_body),
                        onClick = onOpenSync,
                    )
                }
                if (rememberDeviceCameraAccess() != null) {
                    ActionRow(
                        stringResource(Res.string.device_camera),
                        body = stringResource(Res.string.device_camera_body),
                        onClick = onOpenDeviceCamera,
                    )
                }
                SectionHeader(stringResource(Res.string.section_alerts), Modifier.padding(top = 20.dp))
                val notifications = rememberNotificationAccess()
                // Either says when alerts come, so never both.
                if (alertsStopWhenLeft) {
                    if (notifications.allowed) {
                        Hint(stringResource(CoreRes.string.alerts_while_open), Modifier.padding(vertical = 8.dp))
                    } else {
                        NotificationsOffRow(notifications.openSettings)
                    }
                }
                if (canWatchInBackground) {
                    SwitchRow(
                        stringResource(Res.string.watch_in_background),
                        body = stringResource(Res.string.watch_in_background_body),
                        checked = state.watchInBackground,
                        onCheckedChange = { on ->
                            if (on) notifications.request()
                            viewModel.watchInBackground(on)
                        },
                    )
                    if (state.watchInBackground && !notifications.allowed) NotificationsOffRow(notifications.openSettings)
                }
                QuietHoursRows(viewModel)
                state.footage?.let { footage ->
                    SectionHeader(stringResource(Res.string.section_recordings), Modifier.padding(top = 20.dp))
                    val deleted = stringResource(Res.string.footage_deleted)
                    val notDeleted = stringResource(CoreRes.string.footage_not_deleted)
                    FootageRows(
                        footage,
                        viewModel,
                        onDeleteAll = {
                            scope.launch { snackbar.showSnackbar(if (viewModel.deleteFootage()) deleted else notDeleted) }
                        },
                    )
                }
                SectionHeader(stringResource(Res.string.section_privacy), Modifier.padding(top = 20.dp))
                ActionRow(
                    stringResource(Res.string.app_lock),
                    body = stringResource(if (state.isLocked) Res.string.app_lock_on else Res.string.app_lock_body),
                    onClick = onOpenAppLock,
                )
                SectionHeader(stringResource(Res.string.section_advanced), Modifier.padding(top = 20.dp))
                if (state.hasCameras) {
                    SwitchRow(
                        stringResource(CoreRes.string.show_stream_stats),
                        body = stringResource(Res.string.show_stream_stats_body),
                        checked = state.showStreamStats,
                        onCheckedChange = viewModel::showStreamStats,
                    )
                    ActionRow(stringResource(Res.string.export_cameras), onClick = { confirmExport = true })
                }
                ActionRow(stringResource(Res.string.import_cameras), onClick = { if (state.hasCameras) confirmImport = true else pickBackup() })
                ActionRow(
                    stringResource(Res.string.copy_log),
                    onClick = {
                        clipboard.setText(AnnotatedString(copiedLog(version)))
                        scope.launch { snackbar.showSnackbar(logCopied) }
                    },
                )
                SectionHeader(stringResource(Res.string.section_about), Modifier.padding(top = 20.dp))
                Hint(stringResource(Res.string.about_body), Modifier.padding(vertical = 8.dp))
                version?.let { Hint(stringResource(Res.string.about_version, it)) }
            }
        }
    }

    if (confirmExport) {
        ConfirmDialog(
            title = stringResource(Res.string.export_cameras),
            body = stringResource(Res.string.export_cameras_body),
            confirm = stringResource(Res.string.export),
            dismiss = stringResource(CoreRes.string.cancel),
            onConfirm = {
                confirmExport = false
                scope.launch { save(BACKUP_FILE_NAME, viewModel.backup()) }
            },
            onDismiss = { confirmExport = false },
        )
    }
    if (confirmImport) {
        ConfirmDialog(
            title = stringResource(Res.string.import_cameras),
            body = stringResource(Res.string.import_cameras_body),
            confirm = stringResource(Res.string.import_action),
            dismiss = stringResource(CoreRes.string.cancel),
            onConfirm = {
                confirmImport = false
                pickBackup()
            },
            onDismiss = { confirmImport = false },
        )
    }
}

private const val BACKUP_FILE_NAME = "vigil-cameras.json"
