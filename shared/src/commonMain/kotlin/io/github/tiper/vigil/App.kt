package io.github.tiper.vigil

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import io.github.tiper.vigil.feature.cameras.onvif.OnvifSetupScreen
import io.github.tiper.vigil.feature.cameras.wall.CameraWallScreen
import io.github.tiper.vigil.feature.devicecamera.DeviceCameraScreen
import io.github.tiper.vigil.feature.lock.AppLockHost
import io.github.tiper.vigil.feature.lock.AppLockSettingsScreen
import io.github.tiper.vigil.feature.motion.MotionAlertHost
import io.github.tiper.vigil.feature.motion.MotionEventsScreen
import io.github.tiper.vigil.feature.recordings.RecordingsScreen
import io.github.tiper.vigil.feature.settings.CrashReportQuestion
import io.github.tiper.vigil.feature.settings.SettingsScreen
import io.github.tiper.vigil.feature.sync.SyncScreen
import io.github.tiper.vigil.feature.viewer.CameraViewerScreen
import io.github.tiper.vigil.feature.viewer.RecordingResultHost
import io.github.tiper.vigil.navigation.BackStackSaver
import io.github.tiper.vigil.navigation.PlatformBackKeys
import io.github.tiper.vigil.navigation.Route
import io.github.tiper.vigil.ui.input.LastInputHost
import io.github.tiper.vigil.ui.theme.VigilTheme
import io.github.tiper.vigil.ui.window.LocalWindowLifecycle
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.launch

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

/** Goes from the viewer at [from] to the one of [cameraId], unless it's already closing. */
internal fun MutableList<Route>.switchCamera(from: Route, cameraId: CameraId, touring: Boolean, pictureAlone: Boolean) {
    if (lastOrNull() == from) openCamera(cameraId, touring, pictureAlone)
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

/** Goes back from [from], unless a tap during the transition already has: another would close the screen underneath too. */
internal fun MutableList<Route>.close(from: Route) {
    if (lastOrNull() == from) removeAt(lastIndex)
}

/** Goes back from the [editor] of a camera that's saved. Where it was found, there's no more looking to go back to. */
internal fun MutableList<Route>.closeSaved(editor: Route) {
    close(editor)
    close(Route.OnvifSetup)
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
                var tab by rememberSaveable { mutableStateOf(HomeTab.Cameras) }
                PlatformBackKeys(isAtRoot = backStack.size == 1 && tab == HomeTab.Cameras)
                // Motion and recording start with the process, in startBackgroundWork, which says why sync starts here.
                LaunchedEffect(graph) { graph.syncRepository.start() }
                LaunchedEffect(cameraRequests) { cameraRequests.collect { backStack.openCamera(CameraId(it)) } }
                AppLockHost {
                    CrashReportQuestion()
                    var onTheWall by remember { mutableStateOf(emptySet<CameraId>()) }
                    var saying by remember { mutableStateOf(false) }
                    var viewerHasRoom by remember { mutableStateOf(false) }
                    // Kept apart, since the log can be both a tab and a screen of its own over it.
                    var eventOpenInTab by remember { mutableStateOf(false) }
                    var logsWithEventOpen by remember { logsWithEventOpenState() }
                    val small by graph.smallPicture.camera.collectAsStateWithLifecycle()
                    val top = backStack.lastOrNull()
                    // The log's screen stays open under a camera opened from it, with its event still open.
                    val eventOpen = when (top) {
                        is Route.MotionEvents -> logsWithEventOpen.hasEventOpen(top)
                        Route.CameraList -> eventOpenInTab
                        else -> false
                    }
                    val placement = alertPlacement(top, tab, onTheWall, viewerHasRoom, eventOpen)
                    MotionAlertHost(
                        watching = placement.watching,
                        inTheLog = placement.inTheLog,
                        low = placement.low,
                        above = if (placement.overTabs && !windowIsWide()) TAB_BAR_HEIGHT else 0.dp,
                        hold = saying || placement.busy,
                        small = small != null,
                        onOpenCamera = { backStack.openCamera(it) },
                    ) {
                        RecordingResultHost(
                            results = graph.recordingResults,
                            onPlay = { graph.playVideo(it) },
                            onRetry = { graph.appScope.launch { graph.retryUnsavedRecordings() } },
                            overViewer = backStack.lastOrNull() is Route.CameraViewer,
                            overRecordings = backStack.lastOrNull() is Route.Recordings,
                            onSaying = { saying = it },
                        ) {
                            NavDisplay(
                                backStack = backStack,
                                onBack = { if (backStack.size > 1) backStack.removeAt(backStack.lastIndex) },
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
                                        fun open(next: Route) = backStack.open(Route.CameraList, next)
                                        HomeScreen(tab, onTop = backStack.lastOrNull() == Route.CameraList, onTab = { tab = it }) { shown, onWholeScreen ->
                                            when (shown) {
                                                HomeTab.Cameras -> CameraListScreen(
                                                    onAddCamera = { open(Route.OnvifSetup) },
                                                    onEditCamera = { open(Route.CameraEditor(it)) },
                                                    onOpenCamera = { open(Route.CameraViewer(it)) },
                                                    onOpenWall = { open(Route.CameraWall) },
                                                    onOpenSync = { open(Route.Sync) },
                                                )
                                                HomeTab.Events -> MotionEventsScreen(
                                                    onOpenCamera = { open(Route.CameraViewer(it)) },
                                                    onOpenRecording = { open(Route.Recordings(it.cameraId, it.at.toEpochMilliseconds())) },
                                                    onBack = null,
                                                    onEventOpen = {
                                                        onWholeScreen(it)
                                                        eventOpenInTab = it
                                                    },
                                                )
                                                HomeTab.Settings -> SettingsScreen(
                                                    onOpenSync = { open(Route.Sync) },
                                                    onOpenAppLock = { open(Route.AppLock) },
                                                    onOpenDeviceCamera = { open(Route.DeviceCamera) },
                                                    onBack = null,
                                                )
                                            }
                                        }
                                    }
                                    entry<Route.CameraWall>(metadata = pictureScreen) {
                                        CameraWallScreen(
                                            onOpenCamera = { backStack.open(Route.CameraWall, Route.CameraViewer(it)) },
                                            onShowing = { onTheWall = it },
                                            onClose = { backStack.close(Route.CameraWall) },
                                        )
                                    }
                                    entry<Route.CameraEditor>(metadata = taskScreen) { route ->
                                        CameraEditorScreen(
                                            cameraId = route.cameraId,
                                            found = route.found,
                                            at = route.at,
                                            onDone = { backStack.close(route) },
                                            onSaved = { backStack.closeSaved(route) },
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
                                            onBack = { backStack.close(route) },
                                            onEditCamera = { backStack.open(route, Route.CameraEditor(it)) },
                                            onSetUpAlerts = { backStack.open(route, Route.CameraEditor(it, at = EditorFold.Alerts)) },
                                            onOpenRecordings = { backStack.open(route, Route.Recordings(it)) },
                                            onOpenEvents = { event -> backStack.open(route, Route.MotionEvents(route.cameraId, event?.id)) },
                                            onSwitchCamera = { id, touring, alone -> backStack.switchCamera(route, id, touring, alone) },
                                        )
                                    }
                                    entry<Route.Recordings> { route ->
                                        RecordingsScreen(
                                            cameraId = route.cameraId,
                                            at = route.at?.let(Instant::fromEpochMilliseconds),
                                            onEditCamera = { backStack.open(route, Route.CameraEditor(route.cameraId, at = EditorFold.Recording)) },
                                            onBack = { backStack.close(route) },
                                        )
                                    }
                                    entry<Route.OnvifSetup>(metadata = taskScreen) {
                                        OnvifSetupScreen(
                                            onBack = { backStack.close(Route.OnvifSetup) },
                                            onAddCamera = { backStack.open(Route.OnvifSetup, Route.CameraEditor(cameraId = null, found = it)) },
                                        )
                                    }
                                    entry<Route.Sync> {
                                        SyncScreen(onBack = { backStack.close(Route.Sync) })
                                    }
                                    entry<Route.MotionEvents> { route ->
                                        MotionEventsScreen(
                                            camera = route.camera,
                                            event = route.event,
                                            onOpenCamera = { backStack.watchLive(route, it) },
                                            onOpenRecording = { backStack.open(route, Route.Recordings(it.cameraId, it.at.toEpochMilliseconds())) },
                                            onBack = { backStack.close(route) },
                                            onEventOpen = { logsWithEventOpen = logsWithEventOpen.withEventOpen(route, it) },
                                        )
                                    }
                                    entry<Route.AppLock> {
                                        AppLockSettingsScreen(onBack = { backStack.close(Route.AppLock) })
                                    }
                                    entry<Route.DeviceCamera> {
                                        DeviceCameraScreen(onBack = { backStack.close(Route.DeviceCamera) })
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
