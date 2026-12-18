package io.github.tiper.vigil.feature.viewer

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.center
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toOffset
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import dev.zacsweers.metrox.viewmodel.assistedMetroViewModel
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.feature.viewer.resources.Res
import io.github.tiper.vigil.feature.viewer.resources.picture_in_picture
import io.github.tiper.vigil.feature.viewer.resources.picture_in_picture_exit
import io.github.tiper.vigil.ui.chrome.ChromeFade
import io.github.tiper.vigil.ui.chrome.ChromeState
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
import io.github.tiper.vigil.ui.window.LARGE_TEXT
import io.github.tiper.vigil.ui.window.LocalPictureInPicture
import io.github.tiper.vigil.ui.window.clearOfBanner
import io.github.tiper.vigil.ui.window.rememberPictureInPicture
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

/**
 * One camera. Sideways, its picture fills the screen: the controls fade away when left alone, and a
 * tap brings them back. Upright, a wide picture leaves room below it, which goes to what the camera
 * can do and what it saw today; a tap leaves the picture on its own there too. On a remote the arrows
 * steer the camera (or change camera, where it can't turn), and OK moves onto the controls until Back.
 */
@Composable
fun CameraViewerScreen(
    cameraId: CameraId,
    onBack: () -> Unit,
    onEditCamera: (CameraId) -> Unit,
    onSetUpAlerts: (CameraId) -> Unit,
    onOpenRecordings: (CameraId) -> Unit,
    /** One of this camera's events, or all of them for `null`. */
    onOpenEvents: (MotionEvent?) -> Unit,
    onSwitchCamera: (CameraId, touring: Boolean, pictureAlone: Boolean) -> Unit,
    touring: Boolean = false,
    /** Whether to open with the controls away, as after swiping here from a picture that was. */
    pictureAlone: Boolean = false,
    /** Told whether there's a page below the picture, rather than controls over it. */
    onRoomBelow: (Boolean) -> Unit = {},
    onSmall: (Boolean) -> Unit = {},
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

    val camera = (state as? CameraViewerUiState.Ready)?.camera
    val ptzEnabled = camera != null && viewModel.ptz.supportsPtz(camera)
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focusRequester.requestFocus() } }
    var onPicture by remember { mutableStateOf(true) }
    val presets by viewModel.ptz.presets.collectAsStateWithLifecycle()
    val pictureInPicture = rememberPictureInPicture(available = camera != null, portrait = camera?.orientation?.isSideways == true)
    val inPictureInPicture = pictureInPicture.isActive
    DisposableEffect(inPictureInPicture, cameraId) {
        onSmall(inPictureInPicture)
        onDispose { onSmall(false) }
    }
    // Read where it's drawn or acted on: a pinch changes it every frame, which mustn't recompose the whole screen.
    val zoom = remember(cameraId) { mutableStateOf(Zoom.None) }
    val zoomedIn by remember(zoom) { derivedStateOf { zoom.value.isZoomed } }
    val zoomNow: () -> Zoom = remember(zoom) { { zoom.value } }
    val inPictureInPictureNow by rememberUpdatedState(inPictureInPicture)
    // The small window shows the whole picture, and a pan in pixels of the full one can leave it black.
    val pictureZoom: () -> Zoom = remember(zoom) { { if (inPictureInPictureNow) Zoom.None else zoom.value } }
    val window = LocalWindowInfo.current
    var viewSize by remember { mutableStateOf(window.containerSize) }
    var pictureSize by remember { mutableStateOf(IntSize.Zero) }
    var status by remember(cameraId) { mutableStateOf<FeedStatus?>(FeedStatus.Connecting) }
    // Kept, so that coming back from another screen finds the picture as it was left.
    var alone by rememberSaveable { mutableStateOf(pictureAlone) }
    val chrome = rememberChromeState(shown = !alone)
    // Switching by hand keeps a tour going, from the camera switched to.
    val switchTo: (CameraId) -> Unit = { onSwitchCamera(it, touring, alone) }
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

    val portrait = viewSize.height >= viewSize.width
    val aspect = remember(cameraId) { pictureAspect(cameraId.value) ?: WIDE_PICTURE }
    // Only a wide picture leaves room on an upright screen; a tall one fills it.
    val upright = portrait && !inPictureInPicture && camera?.orientation?.isSideways != true && aspect >= 1f
    // A problem with the picture is no time to hide the way out of it, nor is being on a control.
    val pinned = upright || !onPicture || (status != null && status != FeedStatus.Live)
    SideEffect { chrome.pinned = pinned }
    // Sideways the controls go by themselves, which says nothing about how the next camera should open.
    LaunchedEffect(upright, chrome.visible) { alone = upright && !chrome.visible }
    // Whatever's wrong needs its camera's name, and the way out.
    LaunchedEffect(status) { if (status == FeedStatus.Failed) chrome.show() }
    // Turned upright with the controls gone, as they go by themselves sideways.
    var wasUpright by remember { mutableStateOf(upright) }
    LaunchedEffect(upright) {
        if (upright && !wasUpright) chrome.show()
        wasUpright = upright
    }
    // The picture alone is a mode of an upright screen, put on by hand: Back leaves that first, and the camera next.
    NavigationBackHandler(
        state = rememberNavigationEventState(NavigationEventInfo.None),
        isBackEnabled = upright && !chrome.visible,
        onBackCompleted = chrome::show,
    )
    // Upright says it in so many words. With the picture up, which is when the tip can be seen and used.
    LaunchedEffect(ptzEnabled, status, upright) { if (ptzEnabled && !upright && status == FeedStatus.Live) viewModel.offerAimTip() }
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

    val framed = upright && chrome.visible
    LaunchedEffect(framed) { onRoomBelow(framed) }
    // Anything that fills the screen is on black.
    val surround = animateColorAsState(if (framed) MaterialTheme.colorScheme.background else Color.Black)
    val notifications = rememberNotificationAccess()
    val talking = rememberTalking(viewModel.talk, chrome)
    // The small window has no Talk button to stop what a key or a screen reader started, so nothing goes out.
    SideEffect { talking?.small = inPictureInPicture }
    LaunchedEffect(inPictureInPicture) { if (inPictureInPicture) talking?.stop(send = false) }
    val snackbarHostState = rememberViewerMessages(viewModel, talking?.microphone, notifications)
    val presetQuestions = remember { PresetQuestions() }
    if (!inPictureInPicture) PresetDialogs(viewModel.ptz, presetQuestions, chrome)
    val canSavePresets = camera?.let(viewModel.ptz::canSavePresets) == true

    Box(
        Modifier
            .fillMaxSize()
            .drawBehind { drawRect(surround.value) }
            .onSizeChanged { viewSize = it }
            .chromeActivity(chrome)
            .viewerKeys(
                onPicture = onPicture,
                ptz = viewModel.ptz.takeIf { ptzEnabled },
                presets = presets,
                neighbours = neighbours,
                onBackToPicture = { runCatching { focusRequester.requestFocus() } },
                onZoom = { factor -> zoom.value = zoom.value.transformed(factor, pictureSize.center.toOffset(), Offset.Zero, pictureSize) },
                onSwitchCamera = switchTo,
                onControls = {
                    chrome.show()
                    wantControls = true
                },
            )
            .focusRequester(focusRequester)
            .onFocusChanged { onPicture = it.isFocused }
            .focusable(),
    ) {
        CompositionLocalProvider(LocalPictureInPicture provides pictureInPicture) {
            ViewerLayout(
                upright = framed,
                // Big text needs more than a wide picture's height to say what's wrong with it, and what to do.
                aspect = if (status == FeedStatus.Failed && LocalDensity.current.fontScale > LARGE_TEXT) minOf(aspect, 0.75f) else aspect,
                modifier = Modifier.fillMaxSize(),
                picture = {
                    Box(
                        Modifier
                            .onSizeChanged {
                                zoom.value = zoom.value.resized(pictureSize, it, shownAspect(aspect, camera?.orientation))
                                pictureSize = it
                            }
                            // While zoomed in, a drag moves about the picture instead of changing camera.
                            .switchCameraOnSwipe(swipe, neighbours.takeIf { !zoomedIn }, switchTo)
                            .zoomGestures(
                                zoomNow,
                                onTap = chrome::toggle,
                                hold = pictureHold.takeIf { ptzEnabled },
                            ) { zoom.value = it },
                    ) {
                        CameraFeedView(
                            feed = viewModel.feed,
                            contentDescription = camera?.name,
                            // By layout rather than a graphics layer, which iOS video views don't follow.
                            modifier = Modifier.fillMaxSize().offset { IntOffset(swipe.pictureOffset.roundToInt(), 0) },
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
                        ShutterFlash(flashes)
                        if (!inPictureInPicture) {
                            PictureOverlay(
                                viewModel,
                                chrome,
                                framed = framed,
                                recording = recording,
                                touring = touring,
                                neighbours = neighbours,
                                aimingAt = aimedAt.takeIf { aiming || holding },
                                onStopTour = { onSwitchCamera(cameraId, false, false) },
                                onSwitchCamera = switchTo,
                            )
                        }
                    }
                },
                // In picture-in-picture the window is too small to use, so only the picture shows.
                bar = {
                    ChromeFade(chrome.visible && !inPictureInPicture) {
                        ViewerTopBar(
                            name = camera?.name.orEmpty(),
                            overPicture = !framed,
                            status = status,
                            onBack = onBack,
                            backFocus = controlsFocus,
                            actions = {
                                if (!upright) {
                                    if (ptzEnabled) PresetsMenu(viewModel.ptz, canSavePresets, chrome, presetQuestions)
                                    if (!portrait) camera?.let { RotateButton(it.orientation.rotation, viewModel::rotate) }
                                    SoundButton(viewModel)
                                }
                                if (pictureInPicture.canEnter) {
                                    ChromeButton(
                                        VigilIcons.PictureInPicture,
                                        stringResource(Res.string.picture_in_picture),
                                        onClick = pictureInPicture::enter,
                                    )
                                }
                                ViewerMenu(
                                    viewModel,
                                    camera,
                                    chrome,
                                    notifications,
                                    // At every angle: a picture on its side fills the screen, which mustn't take the next turn away.
                                    canRotate = portrait,
                                    onEdit = { onEditCamera(cameraId) },
                                    onRecordings = { onOpenRecordings(cameraId) }.takeIf { viewModel.keepsFootage && !upright },
                                    canTour = neighbours != null,
                                    touring = touring,
                                    onTour = { onSwitchCamera(cameraId, it, false) },
                                )
                            },
                        )
                    }
                },
                panel = {
                    // Nothing above says what colour to write in: the screen is black as often as not.
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onBackground) {
                        // Out here, so that it's as it was left after a look at the picture alone.
                        val place = rememberLazyListState()
                        var moving by rememberSaveable { mutableStateOf(false) }
                        ChromeFade(framed) {
                            ViewerPanel(
                                viewModel,
                                grabber,
                                chrome,
                                talking,
                                presetQuestions,
                                place = place,
                                moving = moving,
                                onMoving = { moving = it },
                                canMove = ptzEnabled,
                                canSavePresets = canSavePresets,
                                onSnapshot = { flashes++ },
                                onSetUpAlerts = { onSetUpAlerts(cameraId) },
                                onRecordings = { onOpenRecordings(cameraId) }.takeIf { viewModel.keepsFootage },
                                onEvents = onOpenEvents,
                            )
                        }
                    }
                },
            )
            CameraSound(viewModel)
            if (inPictureInPicture && pictureInPicture.canExit) {
                // Where the small window is Vigil's own, the way back is too.
                IconButton(onClick = pictureInPicture::exit, modifier = Modifier.align(Alignment.TopEnd)) {
                    Icon(VigilIcons.Fullscreen, contentDescription = stringResource(Res.string.picture_in_picture_exit), tint = Color.White)
                }
            }
            if (!inPictureInPicture) {
                OverlaidControls(
                    viewModel,
                    grabber,
                    talking,
                    visible = chrome.visible && !upright,
                    portrait = portrait,
                    canMove = ptzEnabled,
                    onSnapshot = { flashes++ },
                )
                SnackbarHost(
                    hostState = snackbarHostState,
                    modifier = Modifier.align(Alignment.BottomCenter).clearOfBanner().then(if (upright) Modifier.safeDrawingPadding() else Modifier.clearOfBottomControls(portrait)),
                )
            }
        }
    }
}

/** What's written over the picture itself, and the ways to another camera. */
@Composable
private fun BoxScope.PictureOverlay(
    viewModel: CameraViewerViewModel,
    chrome: ChromeState,
    framed: Boolean,
    recording: TimeMark?,
    touring: Boolean,
    neighbours: CameraViewerViewModel.Neighbours?,
    /** The point of the picture being brought to its middle, or taken hold of. */
    aimingAt: Offset?,
    onStopTour: () -> Unit,
    onSwitchCamera: (CameraId) -> Unit,
) {
    // Clear of the bar, where that's over the picture.
    val below = if (framed) Modifier.padding(top = 8.dp) else Modifier.safeDrawingPadding().padding(top = 56.dp)
    // What's going on stays up with the controls away, clear of them when they aren't.
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.align(Alignment.TopCenter).then(below),
    ) {
        recording?.let { RecordingChip(it) }
        ChromeFade(chrome.visible && touring) { TourChip(onStop = onStopTour) }
    }
    StreamStatsLabel(viewModel.stats, Modifier.align(Alignment.TopStart).then(below).padding(start = if (framed) 8.dp else 16.dp), revealOnTap = true)
    if (neighbours != null) {
        if (lastInput == LastInput.Touch) {
            SpokenSwitchArrows(neighbours, onSwitchCamera)
        } else {
            ChromeFade(chrome.visible, Modifier.matchParentSize()) {
                Box(Modifier.fillMaxSize()) { SwitchArrows(neighbours, onSwitchCamera) }
            }
        }
    }
    if (aimingAt != null) {
        Box(
            Modifier
                .offset { IntOffset(aimingAt.x.roundToInt() - AIM_RING.roundToPx() / 2, aimingAt.y.roundToInt() - AIM_RING.roundToPx() / 2) }
                .size(AIM_RING)
                .border(2.dp, Color.White, CircleShape),
        )
    }
}

/** What the camera can do, over a picture that fills the screen. */
@Composable
private fun BoxScope.OverlaidControls(
    viewModel: CameraViewerViewModel,
    grabber: PictureGrabber,
    talking: Talking?,
    visible: Boolean,
    portrait: Boolean,
    canMove: Boolean,
    onSnapshot: () -> Unit,
) {
    ChromeFade(visible, Modifier.align(Alignment.BottomStart)) {
        CaptureActions(
            viewModel,
            grabber,
            talking,
            stacked = portrait,
            onSnapshot = onSnapshot,
            modifier = Modifier.safeDrawingPadding().padding(16.dp),
        )
    }
    if (canMove) {
        ChromeFade(visible, Modifier.align(Alignment.BottomEnd)) {
            PtzControls(
                viewModel.ptz,
                pad = lastInput == LastInput.Mouse,
                modifier = Modifier
                    .safeDrawingPadding()
                    // Too short a screen to fit under the camera arrow on that side, so beside it.
                    .padding(start = 16.dp, top = 16.dp, bottom = 16.dp, end = if (portrait || lastInput == LastInput.Touch) 16.dp else 72.dp),
            )
        }
    }
}

private val TOUR_STEP = 10.seconds

/** Most cameras', until one of its own pictures says otherwise. */
private const val WIDE_PICTURE = 16f / 9f

private val AIM_RING = 56.dp
