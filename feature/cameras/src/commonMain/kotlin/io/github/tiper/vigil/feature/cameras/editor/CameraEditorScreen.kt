package io.github.tiper.vigil.feature.cameras.editor

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.close
import io.github.tiper.vigil.core.ui.resources.delete
import io.github.tiper.vigil.core.ui.resources.save
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.domain.model.byChannel
import io.github.tiper.vigil.domain.model.hostAndPort
import io.github.tiper.vigil.domain.model.isWorking
import io.github.tiper.vigil.domain.usecase.SaveCameraUseCase.ValidationError
import io.github.tiper.vigil.feature.cameras.DeleteCameraDialog
import io.github.tiper.vigil.feature.cameras.rememberChangeFailures
import io.github.tiper.vigil.feature.cameras.resources.Res
import io.github.tiper.vigil.feature.cameras.resources.add_camera
import io.github.tiper.vigil.feature.cameras.resources.alerts_motion
import io.github.tiper.vigil.feature.cameras.resources.alerts_motion_and_sound
import io.github.tiper.vigil.feature.cameras.resources.alerts_off
import io.github.tiper.vigil.feature.cameras.resources.camera_found
import io.github.tiper.vigil.feature.cameras.resources.camera_found_body
import io.github.tiper.vigil.feature.cameras.resources.connection_working
import io.github.tiper.vigil.feature.cameras.resources.discard
import io.github.tiper.vigil.feature.cameras.resources.discard_title
import io.github.tiper.vigil.feature.cameras.resources.editor_title_add
import io.github.tiper.vigil.feature.cameras.resources.editor_title_edit
import io.github.tiper.vigil.feature.cameras.resources.keep_editing
import io.github.tiper.vigil.feature.cameras.resources.motion_alert_sounds
import io.github.tiper.vigil.feature.cameras.resources.section_alerts
import io.github.tiper.vigil.feature.cameras.resources.section_connection
import io.github.tiper.vigil.feature.cameras.resources.section_picture
import io.github.tiper.vigil.feature.cameras.resources.section_recording
import io.github.tiper.vigil.feature.cameras.resources.section_speaker
import io.github.tiper.vigil.ui.components.ConfirmDialog
import io.github.tiper.vigil.ui.components.Fold
import io.github.tiper.vigil.ui.components.MainButton
import io.github.tiper.vigil.ui.components.SCREEN_MARGIN
import io.github.tiper.vigil.ui.focus.verticalScrollKeepingFocus
import io.github.tiper.vigil.ui.window.clearOfBanner
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraEditorScreen(
    cameraId: CameraId?,
    onDone: () -> Unit,
    found: DiscoveredDevice? = null,
    /** Once there's nothing left to edit: it was saved, or deleted. */
    onSaved: () -> Unit = onDone,
    /** The part to start at, unfolded; `null` for the top. */
    at: EditorFold? = null,
    viewModel: CameraEditorViewModel = assistedMetroViewModel<CameraEditorViewModel, CameraEditorViewModel.Factory> {
        create(cameraId, found)
    },
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state.isSaved) {
        if (state.isSaved) onSaved()
    }
    val snackbar = rememberChangeFailures(viewModel.failures)
    val form = state.form
    val scroll = rememberScrollState()
    var opened by rememberSaveable { mutableStateOf(at) }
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
            state.name,
            onConfirm = {
                confirmDelete = false
                viewModel.delete()
            },
            onDismiss = { confirmDelete = false },
        )
    }
    LaunchedEffect(state.refusals) {
        when {
            state.errors.isEmpty() -> Unit
            // Its field brings itself into view.
            ValidationError.BlankName in state.errors -> Unit
            // The address of a camera that's still being found is at the top.
            state.isNew && !state.isFound -> scroll.animateScrollTo(0)
            else -> {
                opened = EditorFold.Connection
                // Once it has unfolded.
                delay(UNFOLDING)
                scroll.animateScrollTo(scroll.maxValue)
            }
        }
    }
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar, Modifier.clearOfBanner()) },
        // The keyboard is up when something was just typed, and mustn't cover what the snackbar says.
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.union(WindowInsets.ime),
        topBar = {
            TopAppBar(
                title = { Text(stringResource(if (state.isNew) Res.string.editor_title_add else Res.string.editor_title_edit), Modifier.semantics { heading() }) },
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
                        if (!state.isNew) TextButton(onClick = viewModel::save, enabled = !state.isLoading) { Text(stringResource(CoreRes.string.save)) }
                    }
                },
            )
        },
        bottomBar = {
            if (state.isNew && state.isConnected) {
                Box(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)), contentAlignment = Alignment.Center) {
                    MainButton(
                        onClick = viewModel::save,
                        enabled = !state.isSaving,
                        modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(horizontal = SCREEN_MARGIN, vertical = 12.dp).heightIn(min = 52.dp),
                    ) { Text(stringResource(Res.string.add_camera), style = MaterialTheme.typography.titleMedium) }
                }
            }
        },
    ) { padding ->
        if (state.isLoading) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxSize().padding(padding).verticalScrollKeepingFocus(scroll),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(16.dp),
            ) {
                // A new camera is found first, and named once there's something to see.
                if (state.isNew && !state.isFound) ConnectionFields(state, viewModel)
                if (state.isConnected) {
                    CameraPreview(form, viewModel::picture, viewModel::streamProblem)
                    if (state.isFound) {
                        Found()
                        val channels = state.streams.byChannel().size
                        if (channels > 1) AllChannels(channels, enabled = !state.isSaving, viewModel::saveAllChannels)
                    }
                    IdentityFields(state, viewModel)
                    // Not part of any fold: it's an offer, and it goes once taken up or left.
                    state.pathsToShare?.let { SharePathsButton(it) }
                    Settings(state, viewModel, opened, onOpen = { opened = it }, onPaintZones = { paintingZones = true })
                }
            }
        }
    }
}

/** It worked, and what's left to do. */
@Composable
private fun Found() {
    Column(Modifier.padding(top = 8.dp)) {
        Text(
            stringResource(Res.string.camera_found),
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
        )
        Text(stringResource(Res.string.camera_found_body), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A change to the form, from what it is now. */
internal typealias FormChange = ((CameraForm) -> CameraForm) -> Unit

/** The parts of a camera's settings, each folded away until it's wanted. */
enum class EditorFold { Alerts, Recording, Picture, Speaker, Connection }

/** Everything past what the camera is called: what people change most first, and how it's reached last. */
@Composable
private fun Settings(
    state: CameraEditorUiState,
    viewModel: CameraEditorViewModel,
    opened: EditorFold?,
    onOpen: (EditorFold?) -> Unit,
    onPaintZones: () -> Unit,
) {
    val form = state.form
    val part = @Composable { fold: EditorFold, title: StringResource, summary: String?, content: @Composable ColumnScope.() -> Unit ->
        Fold(stringResource(title), summary, open = opened == fold, onOpenChange = { onOpen(fold.takeIf { _ -> it }) }, content = content)
    }
    Column(Modifier.padding(top = 8.dp)) {
        part(EditorFold.Alerts, Res.string.section_alerts, state.alertsSummary()) {
            MotionSection(state, viewModel::updateForm, onPaintZones)
            SoundSection(state, viewModel::updateForm)
            AlertsWhileOpenNote(state)
            EventClipsSection(state, viewModel::updateForm)
        }
        state.recordsBy?.let { by ->
            part(EditorFold.Recording, Res.string.section_recording, stringResource(form.recording.label)) {
                RecordingSection(state, by, viewModel::chooseRecording)
            }
        }
        // A phone being a camera streams upright and is turned from the viewer: nothing to set up here.
        if (!state.isVigilCamera) {
            part(EditorFold.Picture, Res.string.section_picture, form.orientation.rotation.takeIf { it.degrees != 0 }?.let { "${it.degrees}°" }) {
                OrientationSection(form, viewModel::updateForm)
                WebPtzSection(state, viewModel::chooseWebPtz, viewModel::findWebControls, viewModel::updateWebPtzUrl)
            }
        }
        part(EditorFold.Speaker, Res.string.section_speaker, stringResource(form.talkLoudness.label)) {
            TalkLoudnessSection(form, viewModel::updateForm)
        }
        when {
            state.isFound -> part(EditorFold.Connection, Res.string.section_connection, stringResource(Res.string.connection_working).takeIf { state.selectedStream?.isWorking == true }) {
                FoundConnection(state, viewModel)
            }
            // Where one is being found by its full address, these are at the top.
            !state.isNew -> part(EditorFold.Connection, Res.string.section_connection, hostAndPort(form.url).first.ifEmpty { null }) {
                ConnectionFields(state, viewModel)
            }
        }
    }
}

/** What this device alerts about, in a word or two. */
@Composable
private fun CameraEditorUiState.alertsSummary(): String {
    val motion = canSpotMotion && form.motion.enabled
    val sound = (canHearSound || Detection.Sound in detectionKinds) && form.motion.sound != null
    return stringResource(
        when {
            motion && sound -> Res.string.alerts_motion_and_sound
            motion -> Res.string.alerts_motion
            sound -> Res.string.motion_alert_sounds
            else -> Res.string.alerts_off
        },
    )
}

/** How long a fold takes to open. */
private val UNFOLDING = 400.milliseconds
