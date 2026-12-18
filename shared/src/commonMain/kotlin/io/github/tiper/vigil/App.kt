package io.github.tiper.vigil

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavEntryDecorator
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import dev.zacsweers.metrox.viewmodel.LocalMetroViewModelFactory
import io.github.tiper.vigil.di.AppGraph
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.feature.cameras.editor.CameraEditorScreen
import io.github.tiper.vigil.feature.cameras.editor.EditorFold
import io.github.tiper.vigil.feature.cameras.list.CameraListScreen
import io.github.tiper.vigil.feature.settings.SettingsScreen
import io.github.tiper.vigil.feature.cameras.wall.CameraWallScreen
import io.github.tiper.vigil.feature.settings.CrashReportQuestion
import io.github.tiper.vigil.feature.devicecamera.DeviceCameraScreen
import io.github.tiper.vigil.feature.lock.AppLockHost
import io.github.tiper.vigil.feature.lock.AppLockSettingsScreen
import io.github.tiper.vigil.feature.motion.MotionAlertHost
import io.github.tiper.vigil.feature.motion.MotionEventsScreen
import io.github.tiper.vigil.feature.recordings.RecordingsScreen
import io.github.tiper.vigil.feature.cameras.onvif.OnvifSetupScreen
import io.github.tiper.vigil.feature.sync.SyncScreen
import io.github.tiper.vigil.feature.viewer.CameraViewerScreen
import io.github.tiper.vigil.feature.viewer.RecordingResultHost
import io.github.tiper.vigil.navigation.PlatformBackKeys
import io.github.tiper.vigil.navigation.BackStackSaver
import io.github.tiper.vigil.navigation.Route
import io.github.tiper.vigil.ui.input.LastInputHost
import io.github.tiper.vigil.ui.theme.VigilTheme
import io.github.tiper.vigil.ui.window.LocalWindowLifecycle
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Opens [cameraId]'s viewer from anywhere, replacing a viewer that's already open. One of the same
 * camera further down goes too: viewers are keyed by camera, and two entries with one key would
 * be one screen in two places.
 */
internal fun MutableList<Route>.openCamera(cameraId: CameraId, touring: Boolean = false, pictureAlone: Boolean = false) {
    if (lastOrNull() is Route.CameraViewer) removeAt(lastIndex)
    removeAll { it is Route.CameraViewer && it.cameraId == cameraId }
    add(Route.CameraViewer(cameraId, touring, pictureAlone))
}

/** The live picture of [cameraId] from an event at [from]: the viewer it opened from, where that's the one underneath. */
internal fun MutableList<Route>.watchLive(from: Route, cameraId: CameraId) {
    if (lastOrNull() != from) return
    if ((getOrNull(lastIndex - 1) as? Route.CameraViewer)?.cameraId == cameraId) removeAt(lastIndex) else openCamera(cameraId)
}

/** Moves on from [from], unless a tap during the transition already has. */
private fun MutableList<Route>.open(from: Route, next: Route) {
    if (lastOrNull() == from) add(next)
}

/**
 * Keeps taps on a screen from reaching the one underneath while a transition shows both: screens
 * that aren't a Material Surface (the viewer, the wall) would otherwise pass taps on their empty
 * areas through.
 */
private val opaqueToTouches = NavEntryDecorator<Route>(decorate = { entry ->
    Box(Modifier.fillMaxSize().pointerInput(Unit) {}) { entry.Content() }
})

/**
 * Entry point shared by every platform.
 *
 * @param cameraRequests camera ids to open, e.g. from a tapped notification.
 */
@OptIn(ExperimentalTime::class)
@Composable
fun App(graph: AppGraph, cameraRequests: Flow<String> = emptyFlow()) {
    CompositionLocalProvider(
        LocalMetroViewModelFactory provides graph.metroViewModelFactory,
        LocalWindowLifecycle provides LocalLifecycleOwner.current.lifecycle,
    ) {
        VigilTheme {
            LastInputHost {
                val backStack = rememberSaveable(saver = BackStackSaver) { mutableStateListOf<Route>(Route.CameraList) }
                PlatformBackKeys(isAtRoot = backStack.size == 1)
                // Motion and recording start with the process, in startBackgroundWork, which says why sync starts here.
                LaunchedEffect(graph) { graph.syncRepository.start() }
                LaunchedEffect(cameraRequests) { cameraRequests.collect { backStack.openCamera(CameraId(it)) } }
                AppLockHost {
                    CrashReportQuestion()
                    var saying by remember { mutableStateOf(false) }
                    var viewerHasRoom by remember { mutableStateOf(false) }
                    val small by graph.smallPicture.camera.collectAsStateWithLifecycle()
                    MotionAlertHost(
                        watching = setOfNotNull((backStack.lastOrNull() as? Route.CameraViewer)?.cameraId),
                        low = when (backStack.lastOrNull()) {
                            // These have their controls along the bottom, the viewer only over a picture that fills the screen.
                            is Route.CameraViewer -> viewerHasRoom
                            is Route.Recordings, Route.CameraWall -> false
                            else -> true
                        },
                        above = 0.dp,
                        small = small != null,
                        // Somebody filling in a form is busy with it, and the banner would take the place of what comes next.
                        hold = saying || backStack.lastOrNull() is Route.CameraEditor,
                        inTheLog = backStack.lastOrNull() is Route.MotionEvents,
                        onOpenCamera = { backStack.openCamera(it) },
                    ) {
                        RecordingResultHost(
                            results = graph.recordingResults,
                            onPlay = { graph.playVideo(it) },
                            overViewer = backStack.lastOrNull() is Route.CameraViewer,
                            overRecordings = backStack.lastOrNull() is Route.Recordings,
                            onSaying = { saying = it },
                        ) {
                            NavDisplay(
                                backStack = backStack,
                                onBack = { backStack.removeLastOrNull() },
                                transitionSpec = { forward() },
                                popTransitionSpec = { backward() },
                                predictivePopTransitionSpec = { backward() },
                                entryDecorators = listOf(
                                    rememberSaveableStateHolderNavEntryDecorator(),
                                    rememberViewModelStoreNavEntryDecorator(),
                                    opaqueToTouches,
                                ),
                                entryProvider = entryProvider {
                                    entry<Route.CameraList> {
                                        CameraListScreen(
                                            onAddCamera = { backStack.open(Route.CameraList, Route.OnvifSetup) },
                                            onEditCamera = { backStack.open(Route.CameraList, Route.CameraEditor(it)) },
                                            onOpenCamera = { backStack.open(Route.CameraList, Route.CameraViewer(it)) },
                                            onOpenWall = { backStack.open(Route.CameraList, Route.CameraWall) },
                                            onOpenEvents = { backStack.open(Route.CameraList, Route.MotionEvents()) },
                                            onOpenSync = { backStack.open(Route.CameraList, Route.Sync) },
                                            onOpenSettings = { backStack.open(Route.CameraList, Route.Settings) },
                                        )
                                    }
                                    entry<Route.CameraWall>(metadata = pictureScreen) {
                                        CameraWallScreen(
                                            onOpenCamera = { backStack.open(Route.CameraWall, Route.CameraViewer(it)) },
                                            onClose = { backStack.removeLastOrNull() },
                                        )
                                    }
                                    entry<Route.CameraEditor>(metadata = taskScreen) { route ->
                                        CameraEditorScreen(
                                            cameraId = route.cameraId,
                                            found = route.found,
                                            at = route.at,
                                            onDone = { backStack.removeLastOrNull() },
                                            onSaved = {
                                                backStack.removeLastOrNull()
                                                // Found, so there's no more looking to go back to.
                                                if (backStack.lastOrNull() == Route.OnvifSetup) backStack.removeLastOrNull()
                                            },
                                        )
                                    }
                                    // Keyed by camera alone, so turning the tour on or off keeps the viewer as it is.
                                    // The default key is the whole route, which would make it a new screen.
                                    entry<Route.CameraViewer>(clazzContentKey = { "CameraViewer(${it.cameraId.value})" }, metadata = pictureScreen) { route ->
                                        CameraViewerScreen(
                                            cameraId = route.cameraId,
                                            touring = route.touring,
                                            pictureAlone = route.pictureAlone,
                                            onRoomBelow = { viewerHasRoom = it },
                                            onSmall = { graph.smallPicture.report(route.cameraId, it) },
                                            onBack = { backStack.removeLastOrNull() },
                                            onEditCamera = { backStack.open(route, Route.CameraEditor(it)) },
                                            onSetUpAlerts = { backStack.open(route, Route.CameraEditor(it, at = EditorFold.Alerts)) },
                                            onOpenRecordings = { backStack.open(route, Route.Recordings(it)) },
                                            onOpenEvents = { event -> backStack.open(route, Route.MotionEvents(route.cameraId, event?.id)) },
                                            onSwitchCamera = { id, touring, alone -> backStack.openCamera(id, touring, alone) },
                                        )
                                    }
                                    entry<Route.Recordings> { route ->
                                        RecordingsScreen(
                                            cameraId = route.cameraId,
                                            at = route.at?.let(Instant::fromEpochMilliseconds),
                                            onEditCamera = { backStack.open(route, Route.CameraEditor(route.cameraId, at = EditorFold.Recording)) },
                                            onBack = { backStack.removeLastOrNull() },
                                        )
                                    }
                                    entry<Route.OnvifSetup>(metadata = taskScreen) {
                                        OnvifSetupScreen(
                                            onBack = { backStack.removeLastOrNull() },
                                            onAddCamera = { backStack.open(Route.OnvifSetup, Route.CameraEditor(cameraId = null, found = it)) },
                                        )
                                    }
                                    entry<Route.Settings> {
                                        SettingsScreen(
                                            onOpenSync = { backStack.open(Route.Settings, Route.Sync) },
                                            onOpenAppLock = { backStack.open(Route.Settings, Route.AppLock) },
                                            onOpenDeviceCamera = { backStack.open(Route.Settings, Route.DeviceCamera) },
                                            onBack = { backStack.removeLastOrNull() },
                                        )
                                    }
                                    entry<Route.Sync> {
                                        SyncScreen(onBack = { backStack.removeLastOrNull() })
                                    }
                                    entry<Route.MotionEvents> { route ->
                                        MotionEventsScreen(
                                            camera = route.camera,
                                            event = route.event,
                                            onOpenCamera = { backStack.watchLive(route, it) },
                                            onOpenRecording = { backStack.open(route, Route.Recordings(it.cameraId, it.at.toEpochMilliseconds())) },
                                            onBack = { backStack.removeLastOrNull() },
                                        )
                                    }
                                    entry<Route.AppLock> {
                                        AppLockSettingsScreen(onBack = { backStack.removeLastOrNull() })
                                    }
                                    entry<Route.DeviceCamera> {
                                        DeviceCameraScreen(onBack = { backStack.removeLastOrNull() })
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
