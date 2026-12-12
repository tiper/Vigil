package io.github.tiper.vigil.feature.cameras.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.close
import io.github.tiper.vigil.core.ui.resources.delete
import io.github.tiper.vigil.core.ui.resources.save
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.editor_title_add
import io.github.tiper.vigil.feature.cameras.resources.editor_title_edit
import io.github.tiper.vigil.feature.cameras.resources.section_recording
import io.github.tiper.vigil.feature.cameras.resources.discard
import io.github.tiper.vigil.feature.cameras.resources.discard_title
import io.github.tiper.vigil.feature.cameras.resources.keep_editing
import io.github.tiper.vigil.feature.cameras.resources.section_alerts
import io.github.tiper.vigil.feature.cameras.resources.section_picture
import io.github.tiper.vigil.feature.cameras.resources.section_speaker
import io.github.tiper.vigil.feature.cameras.DeleteCameraDialog
import io.github.tiper.vigil.ui.components.ConfirmDialog
import io.github.tiper.vigil.ui.components.SectionHeader
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraEditorScreen(
    cameraId: CameraId?,
    onDone: () -> Unit,
    found: DiscoveredDevice? = null,
    viewModel: CameraEditorViewModel = assistedMetroViewModel<CameraEditorViewModel, CameraEditorViewModel.Factory> {
        create(cameraId, found)
    },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.isSaved) {
        if (state.isSaved) onDone()
    }
    val form = state.form
    val scroll = rememberScrollState()
    var paintingZones by remember { mutableStateOf(false) }
    if (paintingZones) {
        MotionZonesScreen(form, viewModel::picture, viewModel::updateForm, onClose = { paintingZones = false })
        return
    }
    var confirmDiscard by remember { mutableStateOf(false) }
    val leave = { if (state.hasChanges) confirmDiscard = true else onDone() }
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = state.hasChanges,
        onBackCompleted = { confirmDiscard = true },
    )
    if (confirmDiscard) {
        ConfirmDialog(
            title = stringResource(Res.string.discard_title),
            body = null,
            confirm = stringResource(Res.string.discard),
            dismiss = stringResource(Res.string.keep_editing),
            destructive = true,
            onConfirm = onDone,
            onDismiss = { confirmDiscard = false },
        )
    }
    var confirmDelete by remember { mutableStateOf(false) }
    if (confirmDelete) {
        DeleteCameraDialog(
            form.name,
            onConfirm = {
                confirmDelete = false
                viewModel.delete()
            },
            onDismiss = { confirmDelete = false },
        )
    }
    // Every field that can be wrong is near the top.
    LaunchedEffect(state.errors) { if (state.errors.isNotEmpty()) scroll.animateScrollTo(0) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (state.isNew) Res.string.editor_title_add else Res.string.editor_title_edit)) },
                navigationIcon = {
                    IconButton(onClick = leave) { Icon(Icons.Default.Close, contentDescription = stringResource(CoreRes.string.close)) }
                },
                actions = {
                    if (state.isSaving) {
                        CircularProgressIndicator(Modifier.padding(horizontal = 20.dp).size(20.dp), strokeWidth = 2.dp)
                    } else {
                        if (!state.isNew && !state.isLoading) {
                            IconButton(onClick = { confirmDelete = true }) {
                                Icon(Icons.Default.Delete, contentDescription = stringResource(CoreRes.string.delete))
                            }
                        }
                        if (state.isConnected) TextButton(onClick = viewModel::save, enabled = !state.isLoading) { Text(stringResource(CoreRes.string.save)) }
                    }
                },
            )
        },
    ) { padding ->
        if (state.isLoading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(scroll),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(16.dp),
            ) {
                // A new camera is found first, and named once there's something to see.
                if (state.isNew) {
                    ConnectionFields(state, viewModel)
                    if (state.isConnected) {
                        CameraPreview(form, viewModel::picture, viewModel::streamProblem)
                        state.model?.let { model -> state.pathsToShare?.let { SharePathsButton(model, it) } }
                        IdentityFields(form, state.errors, viewModel::updateForm)
                        Settings(state, viewModel) { paintingZones = true }
                    }
                } else {
                    IdentityFields(form, state.errors, viewModel::updateForm)
                    ConnectionFields(state, viewModel)
                    Settings(state, viewModel) { paintingZones = true }
                }
            }
        }
    }
}

/** A change to the form, from what it is now. */
internal typealias FormChange = ((CameraForm) -> CameraForm) -> Unit

/** Everything past finding the camera: its picture, controls, alerts and recording. */
@Composable
private fun Settings(state: CameraEditorUiState, viewModel: CameraEditorViewModel, onPaintZones: () -> Unit) {
    val form = state.form
    SectionHeader(stringResource(Res.string.section_picture), Modifier.padding(top = 12.dp))
    if (!state.isNew) CameraPreview(form, viewModel::picture, viewModel::streamProblem)
    // A phone being a camera streams upright and is turned from the viewer: nothing to set up here.
    if (!state.isVigilCamera) {
        OrientationSection(form, viewModel::updateForm)
        WebPtzSection(state, viewModel::chooseWebPtz, viewModel::findWebControls, viewModel::updateWebPtzUrl)
    }
    SectionHeader(stringResource(Res.string.section_speaker), Modifier.padding(top = 12.dp))
    TalkLoudnessSection(form, viewModel::updateForm)
    SectionHeader(stringResource(Res.string.section_alerts), Modifier.padding(top = 12.dp))
    MotionSection(state, viewModel::updateForm, onPaintZones)
    SoundSection(state, viewModel::updateForm)
    EventClipsSection(state, viewModel::updateForm)
    state.recordsBy?.let { by ->
        SectionHeader(stringResource(Res.string.section_recording), Modifier.padding(top = 12.dp))
        RecordingSection(state, by, viewModel::updateForm)
    }
}
