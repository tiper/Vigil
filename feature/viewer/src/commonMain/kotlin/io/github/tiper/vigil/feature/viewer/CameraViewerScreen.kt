package io.github.tiper.vigil.feature.viewer

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.center
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.feature.viewer.resources.Res
import io.github.tiper.vigil.feature.viewer.resources.picture_in_picture
import io.github.tiper.vigil.feature.viewer.resources.picture_in_picture_exit
import io.github.tiper.vigil.ui.chrome.ChromeFade
import io.github.tiper.vigil.ui.chrome.chromeActivity
import io.github.tiper.vigil.ui.chrome.rememberChromeState
import io.github.tiper.vigil.ui.feed.CameraFeedView
import io.github.tiper.vigil.ui.feed.FeedStatus
import io.github.tiper.vigil.ui.feed.PictureGrabber
import io.github.tiper.vigil.ui.feed.PictureHold
import io.github.tiper.vigil.ui.feed.PlayerSound
import io.github.tiper.vigil.ui.feed.StreamStatsLabel
import io.github.tiper.vigil.ui.feed.Zoom
import io.github.tiper.vigil.ui.feed.pictureAspect
import io.github.tiper.vigil.ui.feed.zoomGestures
import io.github.tiper.vigil.ui.icons.VigilIcons
import io.github.tiper.vigil.ui.input.LastInput
import io.github.tiper.vigil.ui.input.lastInput
import io.github.tiper.vigil.ui.notifications.rememberNotificationAccess
import io.github.tiper.vigil.ui.window.ImmersiveMode
import io.github.tiper.vigil.ui.window.KeepScreenOn
import io.github.tiper.vigil.ui.window.LocalPictureInPicture
import io.github.tiper.vigil.ui.window.rememberPictureInPicture
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/**
 * One camera, full screen. The picture comes first: the controls fade away when left alone, and a
 * tap brings them back. On a remote the arrows steer the camera (or change camera, where it can't
 * turn), and OK moves onto the controls until Back.
 */
@Composable
fun CameraViewerScreen(
    cameraId: CameraId,
    onBack: () -> Unit,
    onEditCamera: (CameraId) -> Unit,
    onOpenRecordings: (CameraId) -> Unit,
    onSwitchCamera: (CameraId, touring: Boolean) -> Unit,
    touring: Boolean = false,
    viewModel: CameraViewerViewModel = assistedMetroViewModel<CameraViewerViewModel, CameraViewerViewModel.Factory> {
        create(cameraId)
    },
) {
    KeepScreenOn()
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(state) {
        // The camera was deleted while open.
        if (state == CameraViewerUiState.Missing) onBack()
    }

    val haptics = LocalHapticFeedback.current
    var flashes by remember { mutableIntStateOf(0) }
    val grabber = remember { PictureGrabber() }
    var aimedAt by remember { mutableStateOf(Offset.Zero) }
    val aiming by viewModel.ptz.aiming.collectAsStateWithLifecycle()
    var holding by remember { mutableStateOf(false) }
    val pictureHold = remember(viewModel) {
        object : PictureHold {
            override fun onStart(at: Offset, size: IntSize) {
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                aimedAt = at
                holding = true
                viewModel.holdPicture(grabber)
            }

            override fun onDrag(by: Offset, size: IntSize) {
                holding = false
                viewModel.ptz.dragPicture(by, size)
            }

            override fun onEnd(still: Offset?, size: IntSize) {
                holding = false
                still?.let { viewModel.ptz.centre(it, size) }
            }
        }
    }
    val snackbarHostState = rememberViewerMessages(viewModel)

    val camera = (state as? CameraViewerUiState.Ready)?.camera
    val ptzEnabled = camera != null && viewModel.ptz.supportsPtz(camera)
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    var onPicture by remember { mutableStateOf(true) }
    val presets by viewModel.ptz.presets.collectAsStateWithLifecycle()
    val pictureInPicture = rememberPictureInPicture(available = camera != null, portrait = camera?.orientation?.isSideways == true)
    val inPictureInPicture = pictureInPicture.isActive
    // Read where it's drawn or acted on: a pinch changes it every frame, which mustn't recompose the whole screen.
    val zoom = remember(cameraId) { mutableStateOf(Zoom.None) }
    val zoomedIn by remember(zoom) { derivedStateOf { zoom.value.isZoomed } }
    val zoomNow: () -> Zoom = remember(zoom) { { zoom.value } }
    val inPictureInPictureNow by rememberUpdatedState(inPictureInPicture)
    // The small window shows the whole picture, and a pan in pixels of the full one can leave it black.
    val pictureZoom: () -> Zoom = remember(zoom) { { if (inPictureInPictureNow) Zoom.None else zoom.value } }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }
    var status by remember(cameraId) { mutableStateOf<FeedStatus?>(FeedStatus.Connecting) }
    // With the picture up, which is when the tip can be seen and used.
    LaunchedEffect(ptzEnabled, status) { if (ptzEnabled && status == FeedStatus.Live) viewModel.offerAimTip() }
    // Switching by hand keeps a tour going, from the camera switched to.
    val switchTo: (CameraId) -> Unit = { onSwitchCamera(it, touring) }
    val recording by viewModel.recording.collectAsStateWithLifecycle()
    // Changing camera ends a recording, which a stray swipe mustn't do.
    val neighbours = viewModel.neighbours.collectAsStateWithLifecycle().value.takeIf { recording == null }
    val next = neighbours?.next
    // A tour holds while zoomed in or recording, which moving on would cut short.
    if (touring && next != null && !zoomedIn && recording == null) {
        LaunchedEffect(next) {
            delay(TOUR_STEP)
            switchTo(next)
        }
    }

    val chrome = rememberChromeState()
    val touch = lastInput == LastInput.Touch
    val mouse = lastInput == LastInput.Mouse
    // A problem with the picture is no time to hide the way out of it, nor is being on a control.
    val pinned = !onPicture || (status != null && status != FeedStatus.Live)
    SideEffect { chrome.pinned = pinned }
    if (!chrome.visible && !inPictureInPicture) ImmersiveMode()
    val controlsFocus = remember { FocusRequester() }
    val swipeScope = rememberCoroutineScope()
    val swipe = remember { CameraSwipe(swipeScope) }
    var wantControls by remember { mutableStateOf(false) }
    LaunchedEffect(wantControls) {
        if (wantControls) {
            // Once the controls have come back, if they'd gone.
            withFrameNanos {}
            runCatching { controlsFocus.requestFocus() }
            wantControls = false
        }
    }

    val portrait = viewSize.height >= viewSize.width
    // A wide picture on an upright screen leaves room around it, which belongs to the app. Anything
    // that fills the screen stays on black, as does the picture on its own, controls away.
    val framed = portrait && !zoomedIn && !inPictureInPicture && camera?.orientation?.isSideways != true
    val aspect = remember(cameraId) { pictureAspect(cameraId.value) ?: WIDE_PICTURE }
    val surround by animateColorAsState(if (framed && chrome.visible) MaterialTheme.colorScheme.background else Color.Black)

    Box(
        Modifier
            .fillMaxSize()
            .background(surround)
            .onSizeChanged { viewSize = it }
            .chromeActivity(chrome)
            .viewerKeys(
                onPicture = onPicture,
                ptz = viewModel.ptz.takeIf { ptzEnabled },
                presets = presets,
                neighbours = neighbours,
                onBackToPicture = { runCatching { focusRequester.requestFocus() } },
                onZoom = { factor -> zoom.value = zoom.value.transformed(factor, viewSize.center.toOffset(), Offset.Zero, viewSize) },
                onSwitchCamera = switchTo,
                onControls = {
                    chrome.show()
                    wantControls = true
                },
            )
            .focusRequester(focusRequester)
            .onFocusChanged { onPicture = it.isFocused }
            .focusable()
            // While zoomed in, a drag moves about the picture instead of changing camera.
            .switchCameraOnSwipe(swipe, neighbours.takeIf { !zoomedIn }, switchTo)
            .zoomGestures(
                zoomNow,
                onTap = chrome::toggle,
                hold = pictureHold.takeIf { ptzEnabled },
            ) { zoom.value = it },
    ) {
        CompositionLocalProvider(LocalPictureInPicture provides pictureInPicture) {
            CameraFeedView(
                feed = viewModel.feed,
                contentDescription = camera?.name,
                // By layout rather than a graphics layer, which iOS video views don't follow.
                modifier = Modifier
                    .align(Alignment.Center)
                    .then(if (framed) Modifier.fillMaxWidth().aspectRatio(aspect) else Modifier.fillMaxSize())
                    .offset { IntOffset(swipe.pictureOffset.roundToInt(), 0) },
                orientation = camera?.orientation ?: PictureOrientation(),
                zoom = pictureZoom,
                playerSound = PlayerSound(on = viewModel.soundOn.collectAsStateWithLifecycle().value, onAvailable = viewModel::onPlayerSound),
                onRetry = viewModel::retry,
                onTrust = viewModel::trust,
                onEdit = { onEditCamera(cameraId) },
                onStatus = { status = it },
                grabber = grabber,
                pictureKey = cameraId.value,
            )
            CameraSound(viewModel)
            ShutterFlash(flashes)
            if (inPictureInPicture && pictureInPicture.canExit) {
                // Where the small window is Vigil's own, the way back is too.
                IconButton(onClick = pictureInPicture::exit, modifier = Modifier.align(Alignment.TopEnd)) {
                    Icon(VigilIcons.Fullscreen, contentDescription = stringResource(Res.string.picture_in_picture_exit), tint = Color.White)
                }
            }
            // In picture-in-picture the window is too small to use, so only the picture shows.
            if (!inPictureInPicture) {
                ChromeFade(chrome.visible, Modifier.align(Alignment.TopCenter)) {
                    ViewerTopBar(
                        name = camera?.name.orEmpty(),
                        overPicture = !framed,
                        status = status,
                        onBack = onBack,
                        backFocus = controlsFocus,
                        actions = {
                            if (ptzEnabled) {
                                PresetsMenu(viewModel.ptz, canSave = camera?.let(viewModel.ptz::canSavePresets) == true, chrome)
                            }
                            camera?.let { RotateButton(it.orientation.rotation, viewModel::rotate) }
                            SoundButton(viewModel)
                            if (pictureInPicture.canEnter) {
                                ChromeButton(
                                    VigilIcons.PictureInPicture,
                                    stringResource(Res.string.picture_in_picture),
                                    onClick = pictureInPicture::enter,
                                )
                            }
                            val showStreamStats by viewModel.showStreamStats.collectAsStateWithLifecycle()
                            val soundAlerts by viewModel.soundAlerts.collectAsStateWithLifecycle()
                            val notifications = rememberNotificationAccess()
                            OptionsMenu(
                                viewModel.info,
                                viewModel.controls,
                                chrome,
                                showStreamStats = showStreamStats,
                                onShowStreamStats = viewModel::setShowStreamStats,
                                onEdit = { onEditCamera(cameraId) },
                                onRecordings = { onOpenRecordings(cameraId) }.takeIf { viewModel.keepsFootage },
                                restartable = camera?.takeIf(viewModel.info::canRestart)?.name,
                                hasInfo = camera?.let(viewModel.info::canShow) == true,
                                canTour = neighbours != null,
                                touring = touring,
                                onTour = { onSwitchCamera(cameraId, it) },
                                soundAlerts = soundAlerts,
                                onSoundAlerts = { on ->
                                    if (on) notifications.request()
                                    viewModel.setSoundAlerts(on)
                                },
                            )
                        },
                    )
                }
                // What's going on stays up with the controls away, clear of them when they aren't.
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.align(Alignment.TopCenter).safeDrawingPadding().padding(top = 56.dp),
                ) {
                    recording?.let { RecordingChip(it) }
                    ChromeFade(chrome.visible && touring) { TourChip(onStop = { onSwitchCamera(cameraId, false) }) }
                }
                StreamStatsLabel(
                    viewModel.stats,
                    Modifier.align(Alignment.TopStart).safeDrawingPadding().padding(start = 16.dp, top = 56.dp),
                    revealOnTap = true,
                )
                neighbours?.let {
                    if (touch) {
                        SpokenSwitchArrows(it, switchTo)
                    } else {
                        ChromeFade(chrome.visible, Modifier.matchParentSize()) {
                            Box(Modifier.fillMaxSize()) { SwitchArrows(it, switchTo) }
                        }
                    }
                }
                ChromeFade(chrome.visible, Modifier.align(Alignment.BottomStart)) {
                    CaptureActions(
                        viewModel,
                        grabber,
                        chrome,
                        stacked = portrait,
                        onSnapshot = { flashes++ },
                        modifier = Modifier.safeDrawingPadding().padding(16.dp),
                    )
                }
                if (ptzEnabled) {
                    ChromeFade(chrome.visible, Modifier.align(Alignment.BottomEnd)) {
                        PtzControls(
                            viewModel.ptz,
                            pad = mouse,
                            modifier = Modifier
                                .safeDrawingPadding()
                                // Too short a screen to fit under the camera arrow on that side, so beside it.
                                .padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = if (portrait || touch) 16.dp else 72.dp),
                        )
                    }
                }
                if (aiming || holding) {
                    Box(
                        Modifier
                            .offset { IntOffset(aimedAt.x.roundToInt() - AIM_RING.roundToPx() / 2, aimedAt.y.roundToInt() - AIM_RING.roundToPx() / 2) }
                            .size(AIM_RING)
                            .border(2.dp, Color.White, CircleShape),
                    )
                }
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.align(Alignment.BottomCenter).clearOfBottomControls(portrait),
                )
            }
        }
    }
}

private val TOUR_STEP = 10.seconds

/** Most cameras', until one of its own pictures says otherwise. */
private const val WIDE_PICTURE = 16f / 9f

private val AIM_RING = 56.dp
