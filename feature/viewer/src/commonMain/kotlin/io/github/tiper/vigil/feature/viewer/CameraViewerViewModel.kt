package io.github.tiper.vigil.feature.viewer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactoryKey
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.model.SavedMedia
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.domain.model.alerting
import io.github.tiper.vigil.domain.model.stream
import io.github.tiper.vigil.domain.service.LumaDecoder
import io.github.tiper.vigil.domain.usecase.CameraControlsUseCase
import io.github.tiper.vigil.domain.usecase.CameraInfoUseCase
import io.github.tiper.vigil.domain.usecase.CameraSpeakerUseCase
import io.github.tiper.vigil.domain.usecase.GetMotionEventPictureUseCase
import io.github.tiper.vigil.domain.usecase.HearsSoundUseCase
import io.github.tiper.vigil.domain.usecase.MarkAimTipSeenUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraAudioUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraFeedUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraWallUseCase
import io.github.tiper.vigil.domain.usecase.ObserveFootageUseCase
import io.github.tiper.vigil.domain.usecase.ObserveMotionEventsUseCase
import io.github.tiper.vigil.domain.usecase.ObserveStreamStatsUseCase
import io.github.tiper.vigil.domain.usecase.ObserveViewSettingsUseCase
import io.github.tiper.vigil.domain.usecase.PtzUseCase
import io.github.tiper.vigil.domain.usecase.RecordCameraUseCase
import io.github.tiper.vigil.domain.usecase.RecordingSupportUseCase
import io.github.tiper.vigil.domain.usecase.RestartCameraUseCase
import io.github.tiper.vigil.domain.usecase.RetryCameraFeedUseCase
import io.github.tiper.vigil.domain.usecase.RotateCameraUseCase
import io.github.tiper.vigil.domain.usecase.SetShowStreamStatsUseCase
import io.github.tiper.vigil.domain.usecase.SetSoundAlertsUseCase
import io.github.tiper.vigil.domain.usecase.TakeSnapshotUseCase
import io.github.tiper.vigil.domain.usecase.TrustCameraCertificateUseCase
import io.github.tiper.vigil.ui.feed.PictureGrabber
import io.github.tiper.vigil.ui.launchCatching
import io.github.tiper.vigil.ui.time.currentTimeZone
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AssistedInject
class CameraViewerViewModel(
    @Assisted cameraId: CameraId,
    observeCamera: ObserveCameraUseCase,
    observeCameraFeed: ObserveCameraFeedUseCase,
    observeCameraAudio: ObserveCameraAudioUseCase,
    observeCameraWall: ObserveCameraWallUseCase,
    private val observeStreamStats: ObserveStreamStatsUseCase,
    private val observeViewSettings: ObserveViewSettingsUseCase,
    private val markAimTipSeen: MarkAimTipSeenUseCase,
    private val setShowStreamStats: SetShowStreamStatsUseCase,
    private val retryFeed: RetryCameraFeedUseCase,
    restartCamera: RestartCameraUseCase,
    cameraInfo: CameraInfoUseCase,
    private val trustCertificate: TrustCameraCertificateUseCase,
    ptzUseCase: PtzUseCase,
    private val takeSnapshot: TakeSnapshotUseCase,
    private val recordCamera: RecordCameraUseCase,
    private val recordingSupport: RecordingSupportUseCase,
    cameraSpeaker: CameraSpeakerUseCase,
    cameraControls: CameraControlsUseCase,
    private val rotateCamera: RotateCameraUseCase,
    hearsSound: HearsSoundUseCase,
    private val setSoundAlerts: SetSoundAlertsUseCase,
    observeEvents: ObserveMotionEventsUseCase,
    private val getEventPicture: GetMotionEventPictureUseCase,
    observeFootage: ObserveFootageUseCase,
    private val lumaDecoder: LumaDecoder,
) : ViewModel() {

    val state: StateFlow<CameraViewerUiState> = observeCamera(cameraId)
        .map { camera -> camera?.let(CameraViewerUiState::Ready) ?: CameraViewerUiState.Missing }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CameraViewerUiState.Loading)

    private val shown: Camera? get() = (state.value as? CameraViewerUiState.Ready)?.camera

    private var lastFrame: CameraFeed.Frame? = null
    private val _canCapture = MutableStateFlow(false)

    /**
     * Restarts the stream whenever the camera's address or sign-in change. Every collector shares the one
     * connection, and starts from its latest keyframe: the picture needs that to appear at once.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val feed: Flow<CameraFeed> = state
        .filterIsInstance<CameraViewerUiState.Ready>()
        .distinctUntilChangedBy { it.camera.stream }
        .flatMapLatest { observeCameraFeed(it.camera) }
        .onEach { feed ->
            // A stalled picture is still the latest one, and can still be saved.
            if (feed == CameraFeed.Stalled) return@onEach
            lastFrame = feed as? CameraFeed.Frame
            _canCapture.value = feed is CameraFeed.Frame || feed is CameraFeed.Video || feed is CameraFeed.PlatformPlayback
        }

    /** Tries a failing camera again now. */
    fun retry() {
        shown?.let(retryFeed::invoke)
    }

    /** Accepts [certificate] for this camera from now on, which reconnects it. */
    fun trust(certificate: String) {
        val id = shown?.id ?: return
        change { trustCertificate(id, certificate) }
    }

    /**
     * The cameras either side of this one, in the camera list's order and group, wrapping round.
     * `null` with no other camera to go to.
     */
    val neighbours: StateFlow<Neighbours?> = observeCameraWall()
        .map { wall ->
            val ids = wall.cameras.map { it.id }
            val index = ids.indexOf(cameraId)
            if (index < 0 || ids.size < 2) null
            else Neighbours(previous = ids[(index - 1 + ids.size) % ids.size], next = ids[(index + 1) % ids.size])
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    data class Neighbours(val previous: CameraId, val next: CameraId)

    private val camera: Flow<Camera> = state.filterIsInstance<CameraViewerUiState.Ready>().map { it.camera }.distinctUntilChanged()

    /** The camera's sound, for the player while [soundOn]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val audio: Flow<AudioChunk> = camera.flatMapLatest { observeCameraAudio(it) }

    private val playerHasAudio = MutableStateFlow(false)

    /**
     * Whether the camera sends sound Vigil can play: its first chunk shows the sound button, or
     * the platform player finding a sound track, where one plays the camera.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val hasAudio: StateFlow<Boolean> = combine(
        camera.flatMapLatest { observeCameraAudio(it).take(1).map { true }.onStart { emit(false) } },
        playerHasAudio,
    ) { decoded, player -> decoded || player }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /** The platform player found a sound track. */
    fun onPlayerSound() {
        playerHasAudio.value = true
    }

    private val _soundOn = MutableStateFlow(false)

    /** Off whenever the viewer opens. */
    val soundOn: StateFlow<Boolean> = _soundOn.asStateFlow()

    fun toggleSound() {
        _soundOn.update { !it }
    }

    val showStreamStats: StateFlow<Boolean> = observeViewSettings()
        .map { it.showStreamStats }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    /**
     * Whether this device is subscribed to what the camera hears, its sound alerts, kept to this
     * device alone; `null` for a camera it can't hear, which sends no sound.
     */
    val soundAlerts: StateFlow<Boolean?> = hearsSound().let { hears ->
        combine(camera, observeViewSettings()) { camera, settings ->
            if (hears && camera.source is StreamSource.Rtsp) settings.alerting(camera).motion.sound != null else null
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    }

    fun setSoundAlerts(on: Boolean) {
        val camera = shown ?: return
        change { setSoundAlerts.invoke(camera, on) }
    }

    fun notificationsOff() {
        _messages.trySend(ViewerMessage.NotificationsOff)
    }

    /** Whether this device watches or listens for anything on this camera, without which its day stays empty. */
    val alertsOn: StateFlow<Boolean?> = combine(camera, observeViewSettings()) { camera, settings ->
        settings.alerting(camera).motion.alerts
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** What the camera saw today; `null` while loading. */
    @OptIn(ExperimentalTime::class)
    val day: StateFlow<CameraDay?> = combine(observeEvents(), days()) { events, now -> cameraDay(cameraId, events, now, currentTimeZone()) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** How much of today was recorded, as fractions of the day; `null` while loading. Apart from [day], since a recording grows all the time. */
    @OptIn(ExperimentalTime::class)
    val recordedToday: StateFlow<List<ClosedRange<Float>>?> = combine(observeFootage(cameraId), days()) { footage, now -> recordedOn(footage, now, currentTimeZone()) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    suspend fun eventPicture(event: MotionEvent): ByteArray? = getEventPicture(event)

    /** Now, and again as each day starts. */
    @OptIn(ExperimentalTime::class)
    private fun days(): Flow<Instant> = flow {
        while (true) {
            val now = Clock.System.now()
            emit(now)
            delay(dayOf(now, currentTimeZone()).second - now)
        }
    }

    /** Pressing and holding the picture shows nothing until it's done, so it's told once. */
    fun offerAimTip() {
        launchCatching {
            if (observeViewSettings().first().aimTipSeen) return@launchCatching
            markAimTipSeen()
            _messages.send(ViewerMessage.AimTip)
        }
    }

    fun setShowStreamStats(show: Boolean) {
        launchCatching { setShowStreamStats.invoke(show) }
    }

    /** The camera's stream stats while the setting is on, otherwise `null`. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val stats: Flow<StreamStats?> = combine(state, showStreamStats) { state, show ->
        (state as? CameraViewerUiState.Ready)?.camera?.takeIf { show }
    }
        .distinctUntilChanged()
        .flatMapLatest { camera -> camera?.let(observeStreamStats::invoke) ?: flowOf(null) }

    /** Whether there's a picture to capture. */
    val canCapture: StateFlow<Boolean> = _canCapture.asStateFlow()

    val canRecord: Boolean get() = recordCamera.isSupported

    /** Whether this device can record cameras by itself, so there may be recordings to look through. */
    val keepsFootage: Boolean get() = recordingSupport.isSupported

    private val _recording = MutableStateFlow<TimeMark?>(null)

    /** When the current recording started, or `null` when not recording. */
    val recording: StateFlow<TimeMark?> = _recording.asStateFlow()

    private var recordingJob: Job? = null

    private val _messages = Channel<ViewerMessage>(Channel.BUFFERED)
    val messages: Flow<ViewerMessage> = _messages.receiveAsFlow()

    /** @param grabber reads the picture from a video, which only the view playing it has. */
    fun takeSnapshot(grabber: PictureGrabber) {
        val camera = shown ?: return
        val frame = lastFrame
        viewModelScope.launch {
            val saved = catching { (frame?.jpeg ?: grabber.picture())?.let { takeSnapshot(camera, it) } }.getOrNull()
            _messages.send(saved?.let(ViewerMessage::SnapshotSaved) ?: ViewerMessage.SaveFailed)
        }
    }

    fun toggleRecording() {
        // One that ended by itself, even before it was kept here, is done with.
        recordingJob?.takeUnless { it.isCompleted }?.let {
            // Cancelling is how a recording stops; the use case then finishes the file.
            it.cancel()
            return
        }
        val camera = shown ?: return
        _recording.value = TimeSource.Monotonic.markNow()
        recordingJob = viewModelScope.launch { recordCamera(camera) }.apply {
            invokeOnCompletion {
                recordingJob = null
                _recording.value = null
            }
        }
    }

    val controls = ViewerControls(viewModelScope, cameraControls, camera, _messages) { shown }

    val talk = ViewerTalk(viewModelScope, cameraSpeaker, camera, _messages) { shown }

    val info = ViewerInfo(viewModelScope, cameraInfo, restartCamera, _messages) { shown }

    /** Turns the camera's picture a quarter clockwise, here and wherever else it's shown or recorded. */
    fun rotate() {
        val camera = shown ?: return
        change { rotateCamera(camera.id) }
    }

    /** Changes what's stored about the camera, or says that it couldn't be. */
    private fun change(block: suspend () -> Unit) {
        launchCatching(onFailure = { _messages.trySend(ViewerMessage.NotSaved) }) { block() }
    }

    val ptz = ViewerPtz(viewModelScope, ptzUseCase, camera, hasPicture = _canCapture) { shown }

    /** The picture was pressed and held: readies [dragPicture] and [centre] for how it's shown. */
    fun holdPicture(grabber: PictureGrabber) {
        viewModelScope.launch {
            val stats = shown?.let { observeStreamStats(it).first() }
            val width = stats?.width
            val height = stats?.height
            ptz.pictureAspect = if (width != null && height != null) width.toFloat() / height else grabbedAspect(grabber) ?: return@launch
        }
    }

    /** Where the stream's size isn't measured, as with a player that opens the camera itself. */
    private suspend fun grabbedAspect(grabber: PictureGrabber): Float? =
        (lastFrame?.jpeg ?: grabber.picture())
            ?.let { withContext(Dispatchers.Default) { lumaDecoder.decode(it) } }
            ?.let { it.width.toFloat() / it.height }

    @AssistedFactory
    @ManualViewModelAssistedFactoryKey
    @ContributesIntoMap(AppScope::class)
    interface Factory : ManualViewModelAssistedFactory {
        fun create(cameraId: CameraId): CameraViewerViewModel
    }
}

sealed interface ViewerMessage {
    val isFailure: Boolean get() = this is SaveFailed || this is NotSaved || this is MicrophoneFailed || this is SpeakerFailed || this is RestartFailed || this is ControlFailed

    data class SnapshotSaved(val media: SavedMedia) : ViewerMessage
    data object SaveFailed : ViewerMessage

    /** A change to the camera couldn't be stored, as on a full disk. */
    data object NotSaved : ViewerMessage

    /** A press too short to be someone talking. */
    data object HoldToTalk : ViewerMessage
    data object MicrophoneFailed : ViewerMessage

    /** Vigil may not use it, until the user says otherwise in the system's settings. */
    data object MicrophoneRefused : ViewerMessage

    /** Sound alerts were turned on, but the system won't show them. */
    data object NotificationsOff : ViewerMessage
    data object SpeakerFailed : ViewerMessage
    data object ControlFailed : ViewerMessage
    data object AimTip : ViewerMessage
    data object Restarting : ViewerMessage
    data object RestartFailed : ViewerMessage
}

sealed interface CameraViewerUiState {
    data object Loading : CameraViewerUiState
    data object Missing : CameraViewerUiState
    data class Ready(val camera: Camera) : CameraViewerUiState
}
