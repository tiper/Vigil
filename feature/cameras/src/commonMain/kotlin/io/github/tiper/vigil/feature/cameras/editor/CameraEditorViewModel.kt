package io.github.tiper.vigil.feature.cameras.editor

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
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraBrand
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DetectedStream
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.RTSPS_PORT
import io.github.tiper.vigil.domain.model.RecordingMode
import io.github.tiper.vigil.domain.model.StreamDetection
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.StreamTrial
import io.github.tiper.vigil.domain.model.WebPtz
import io.github.tiper.vigil.domain.model.WebPtzBrand
import io.github.tiper.vigil.domain.model.authority
import io.github.tiper.vigil.domain.model.groups
import io.github.tiper.vigil.domain.model.hostAndPort
import io.github.tiper.vigil.domain.model.isSecure
import io.github.tiper.vigil.domain.model.isWorking
import io.github.tiper.vigil.domain.model.rtspBase
import io.github.tiper.vigil.domain.model.scheme
import io.github.tiper.vigil.domain.model.signIn
import io.github.tiper.vigil.domain.model.urlHost
import io.github.tiper.vigil.domain.model.withoutProtectTls
import io.github.tiper.vigil.domain.usecase.AddCameraChannelsUseCase
import io.github.tiper.vigil.domain.usecase.DeleteCameraUseCase
import io.github.tiper.vigil.domain.usecase.DetectCameraStreamsUseCase
import io.github.tiper.vigil.domain.usecase.FindStreamProblemUseCase
import io.github.tiper.vigil.domain.usecase.FindWebPtzUseCase
import io.github.tiper.vigil.domain.usecase.GetDetectionKindsUseCase
import io.github.tiper.vigil.domain.usecase.HearsSoundUseCase
import io.github.tiper.vigil.domain.usecase.LearnStreamPathsUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCamerasUseCase
import io.github.tiper.vigil.domain.usecase.ObserveOwnAlertsUseCase
import io.github.tiper.vigil.domain.usecase.ObserveRecordingModeUseCase
import io.github.tiper.vigil.domain.usecase.ObserveViewSettingsUseCase
import io.github.tiper.vigil.domain.usecase.RecordCameraUseCase
import io.github.tiper.vigil.domain.usecase.RecordingSupportUseCase
import io.github.tiper.vigil.domain.usecase.SaveCameraUseCase
import io.github.tiper.vigil.domain.usecase.SetOwnAlertsUseCase
import io.github.tiper.vigil.domain.usecase.SetRecordingModeUseCase
import io.github.tiper.vigil.domain.usecase.SetWatchInBackgroundUseCase
import io.github.tiper.vigil.domain.usecase.SpotsMotionInVideoUseCase
import io.github.tiper.vigil.domain.usecase.TakeCameraPictureUseCase
import io.github.tiper.vigil.feature.cameras.ChangeFailure
import io.github.tiper.vigil.ui.launchCatching
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Adds a new camera when [cameraId] is `null`, otherwise edits the existing one. A new one can
 * start from a camera the scan [found], with its name, address and, for a bare RTSP stream, port
 * filled in.
 */
@AssistedInject
class CameraEditorViewModel(
    @Assisted private val cameraId: CameraId?,
    @Assisted private val found: DiscoveredDevice?,
    observeCamera: ObserveCameraUseCase,
    private val saveCamera: SaveCameraUseCase,
    private val deleteCamera: DeleteCameraUseCase,
    private val detectStreams: DetectCameraStreamsUseCase,
    private val addChannels: AddCameraChannelsUseCase,
    private val findWebPtz: FindWebPtzUseCase,
    private val getDetectionKinds: GetDetectionKindsUseCase,
    spotsMotionInVideo: SpotsMotionInVideoUseCase,
    hearsSound: HearsSoundUseCase,
    recordCamera: RecordCameraUseCase,
    recordingSupport: RecordingSupportUseCase,
    observeRecordingMode: ObserveRecordingModeUseCase,
    private val setRecordingMode: SetRecordingModeUseCase,
    private val observeOwnAlerts: ObserveOwnAlertsUseCase,
    private val setOwnAlerts: SetOwnAlertsUseCase,
    private val setWatchInBackground: SetWatchInBackgroundUseCase,
    private val takePicture: TakeCameraPictureUseCase,
    private val findStreamProblem: FindStreamProblemUseCase,
    private val learnStreamPaths: LearnStreamPathsUseCase,
    observeCameras: ObserveCamerasUseCase,
    observeViewSettings: ObserveViewSettingsUseCase,
) : ViewModel() {

    private val _state = MutableStateFlow(
        CameraEditorUiState(
            isNew = cameraId == null,
            isLoading = cameraId != null,
            spotsMotionInVideo = spotsMotionInVideo(),
            hearsSound = hearsSound(),
            savesClips = recordCamera.isSupported,
            recordsBy = recordingSupport.background.takeIf { recordingSupport.isSupported },
            form = found?.let { device ->
                val (host, port) = hostAndPort(device.url)
                // An ONVIF service's port is its web server's, not the streams': the search still asks the service where it was found.
                CameraForm(address = urlHost(host), port = port.takeUnless { device.isOnvif }?.toString().orEmpty())
            } ?: CameraForm(),
            suggestedName = found?.let { it.name ?: it.hardware },
        ),
    )
    val state: StateFlow<CameraEditorUiState> = _state.asStateFlow()

    init {
        if (cameraId != null) {
            viewModelScope.launch {
                val camera = observeCamera(cameraId).first()
                val recording = observeRecordingMode(cameraId).first()
                val alerts = camera?.let { observeOwnAlerts(it).first() }
                edit {
                    if (camera == null) it.copy(isLoading = false)
                    // Compared with as it's shown, so just opening the editor isn't an unsaved change.
                    else it.copy(form = camera.toForm(recording, alerts ?: camera.motion), sharedAlerts = camera.motion, isLoading = false, onvif = camera.onvif).recordingWhatItCan().let { loaded -> loaded.copy(savedForm = loaded.form) }
                }
            }
        }
    }

    init {
        viewModelScope.launch {
            // Asked again only when the camera's ONVIF device changes, with the sign-in the form has then.
            _state.map { it.onvif }.distinctUntilChanged().collectLatest { binding ->
                val kinds = binding?.let { getDetectionKinds(it, _state.value.form.credentials) }.orEmpty()
                edit { it.copy(detectionKinds = kinds) }
            }
        }
    }

    init {
        viewModelScope.launch {
            combine(observeCameras(), observeViewSettings(), ::Pair).collect { (cameras, settings) ->
                val others = cameras.filter { it.id != cameraId }
                edit {
                    it.copy(
                        takenNames = others.mapTo(mutableSetOf()) { camera -> camera.name.trim().lowercase() },
                        groups = others.groups(settings.groupOrder),
                    )
                }
            }
        }
    }

    /** Every change to the state goes through here, so the rules below hold whatever changed. */
    private fun edit(transform: (CameraEditorUiState) -> CameraEditorUiState) =
        _state.update { transform(it).forgettingTheCameraBefore(it).recordingWhatItCan() }

    /**
     * Another host in the address in use ends a search for web controls, which asks the one before.
     * While adding, it's another camera: what came with the first one goes.
     */
    private fun CameraEditorUiState.forgettingTheCameraBefore(before: CameraEditorUiState): CameraEditorUiState {
        if (host == before.host) return this
        findingWebControls?.cancel()
        if (!isNew) return copy(webPtzSearch = null)
        return copy(
            form = form.copy(
                // Back at the first address, the full one typed for another camera goes too.
                url = form.url.takeIf { isAdvanced }.orEmpty(),
                previewUrl = form.previewUrl.takeUnless { hostOf(it) == before.host }.orEmpty(),
                webPtz = null,
            ),
            suggestedName = null,
            webPtzSearch = null,
        ).withoutWhatWasFound()
    }

    /** Without what the search found: it belongs to the address and sign-in it was made with. */
    private fun CameraEditorUiState.withoutWhatWasFound(): CameraEditorUiState =
        copy(detection = null, selectedStream = null, onvif = null, unfound = emptySet())

    /** The host of the address in use: the one typed to find the camera, or the full one where that's edited or the only one. */
    private val CameraEditorUiState.host: String get() = hostOf(if (isAdvanced || form.address.isBlank()) form.url else form.address)

    /** Recording on motion where motion can't be spotted, after a change of protocol or address, stops. */
    private fun CameraEditorUiState.recordingWhatItCan(): CameraEditorUiState =
        if (form.recording == RecordingMode.Motion && !canSpotMotion) copy(form = form.copy(recording = RecordingMode.Off)) else this

    private var detecting: Job? = null
    private var findingWebControls: Job? = null

    fun updateForm(transform: (CameraForm) -> CameraForm) {
        edit { state ->
            val form = transform(state.form).keepingMotionAndRecordingTogether(state.form)
            if (state.isAdvanced || form.connection == state.form.connection) {
                state.copy(form = form, errors = emptySet())
            } else {
                // What was found belongs to the old address or sign-in.
                detecting?.cancel()
                state.copy(
                    form = form.copy(url = "", previewUrl = ""),
                    errors = emptySet(),
                    isDetecting = false,
                    trying = null,
                ).withoutWhatWasFound()
            }
        }
    }

    /**
     * Recording on motion needs motion detection: choosing it turns detection on, and turning
     * detection off stops it.
     */
    private fun CameraForm.keepingMotionAndRecordingTogether(before: CameraForm): CameraForm = when {
        recording == RecordingMode.Motion && before.recording != RecordingMode.Motion -> copy(motion = motion.copy(enabled = true))
        !motion.enabled && before.motion.enabled && recording == RecordingMode.Motion -> copy(recording = RecordingMode.Off)
        else -> this
    }

    /**
     * Lets go of the camera that was found, to look for another one. Does nothing during a save,
     * which would otherwise finish on the next camera's form.
     */
    fun findAnother() {
        if (_state.value.isSaving) return
        edit {
            it.copy(
                form = it.form.copy(url = "", previewUrl = ""),
                suggestedName = null,
                errors = emptySet(),
            ).withoutWhatWasFound()
        }
    }

    fun setAdvanced(advanced: Boolean) {
        // It would put the stream it finds over the full address typed.
        stopDetecting()
        edit {
            val form = it.form.withSignInApart()
            val start = form.fullAddress()
            it.copy(
                form = when {
                    start == null -> form
                    // What was typed so far starts the full address, unless there's one already.
                    advanced && form.url.isBlank() -> form.withUrl(start)
                    !advanced && form.url == start -> form.copy(url = "")
                    else -> form
                },
                isAdvanced = advanced,
                errors = emptySet(),
            )
        }
    }

    fun detect() {
        // A pasted address's own sign-in goes in the fields for it, in place of what they hold, so the camera is saved with it.
        edit { it.copy(form = it.form.withSignInApart()) }
        val form = _state.value.form
        if (form.address.isBlank()) return
        detecting?.cancel()
        edit {
            // What the last search filled in goes with it; what the user typed stays.
            val filled = it.streams.map { stream -> stream.source.url }.toSet()
            it.copy(
                isDetecting = true,
                trying = null,
                detection = null,
                selectedStream = null,
                unfound = emptySet(),
                form = it.form.copy(
                    url = it.form.url.takeIf { url -> url.trim() !in filled }.orEmpty(),
                    previewUrl = it.form.previewUrl.takeIf { url -> url.trim() !in filled }.orEmpty(),
                ),
            )
        }
        detecting = viewModelScope.launch {
            val detection = catching {
                detectStreams(form.address, form.port.toIntOrNull(), Credentials(form.username.trim(), form.password), form.foundDeviceService) { number, of ->
                    edit { it.copy(trying = Trying(number, of)) }
                }
            }.getOrElse {
                // Whatever went wrong, the search ends rather than spinning on.
                StreamDetection.Unreachable(it.message.orEmpty())
            }
            edit { it.copy(isDetecting = false, trying = null, detection = detection) }
            val best = (detection as? StreamDetection.Found)?.streams?.first()
            when {
                best != null && best.isWorking -> {
                    selectStream(best)
                    // A smaller stream that was tried and failed is said so; a camera with just one has nothing missing.
                    val failedSub = detection.streams.any { it.channel == best.channel && it != best && !it.isWorking }
                    if (failedSub) edit { if (it.form.previewUrl.isBlank()) it.copy(unfound = setOf(StreamRole.Grids)) else it }
                }
                // Nothing that played: rather an empty field the user fills than a guess that misleads them.
                detection is StreamDetection.Found || detection is StreamDetection.NotFound -> edit {
                    it.copy(
                        unfound = setOf(StreamRole.FullScreen, StreamRole.Grids),
                        form = if (it.form.url.isBlank()) it.form.copy(protocol = Protocol.Rtsp) else it.form,
                    )
                }
            }
        }
    }

    /** The ONVIF address the scan [found], unless another host was typed since: that's another camera, not to be sent this one's sign-in. */
    private val CameraForm.foundDeviceService: String?
        get() = found?.takeIf { it.isOnvif && hostOf(it.url) == hostOf(address) }?.url

    /**
     * For a stream detection couldn't find, typed into the field left for it: picks the protocol
     * by its scheme, as the user has no other way to say it there, and names a camera still unnamed.
     */
    fun typeStreamUrl(role: StreamRole, url: String) {
        updateForm { form ->
            when (role) {
                StreamRole.FullScreen -> form.withUrl(url)
                StreamRole.Grids -> form.copy(previewUrl = url)
            }
        }
        // As a found stream is, since the name field comes only once there's a stream.
        if (role == StreamRole.FullScreen) edit { it.suggestingAName() }
    }

    /** Gives up looking, and lets go of the camera. */
    fun stopDetecting() {
        detecting?.cancel()
        edit { it.copy(isDetecting = false, trying = null) }
    }

    fun selectStream(stream: DetectedStream) {
        edit {
            // A main stream shows in grids through the camera's smaller one, when it has one.
            val sub = it.streams
                .firstOrNull { other -> other.isSubStream && other.channel == stream.channel && other.source.protocol == stream.source.protocol }
                ?.takeIf { !stream.isSubStream }
            // Found without a sign-in, yet given one for the stream, which won't play without it.
            val signIn = stream.credentials?.takeIf { _ -> it.form.username.isBlank() }
            it.suggestingAName(stream).copy(
                form = it.form.copy(
                    protocol = stream.source.protocol,
                    url = stream.source.url,
                    previewUrl = sub?.source?.url.orEmpty(),
                    username = signIn?.username ?: it.form.username,
                    password = signIn?.password ?: it.form.password,
                ),
                selectedStream = stream,
                onvif = stream.onvif,
                errors = emptySet(),
            )
        }
    }

    /** A camera with no name yet is called what it says it is, else the brand whose address it answered, else its address, which as pasted may hold a password. */
    private fun CameraEditorUiState.suggestingAName(stream: DetectedStream? = null): CameraEditorUiState = if (name.isNotBlank()) this else copy(
        suggestedName = model?.toString()?.ifEmpty { null } ?: stream?.name?.takeIf { stream.onvif == null } ?: hostAndPort(form.address).first,
    )

    /**
     * For cameras detection couldn't place: fills in [brand]'s usual address to check and save, or
     * just the camera's own for one that isn't listed. A camera typed on HTTPS or RTSPS stays on
     * RTSPS, at its usual port unless one was typed with rtsp(s)://, with no scheme, or in the port
     * field: a brand's own port is for plain RTSP, and one typed with http(s):// is the web page's.
     */
    fun chooseBrand(brand: CameraBrand?) {
        val form = _state.value.form
        val (host, typedPort) = hostAndPort(form.address)
        val scheme = scheme(form.address.trim())
        val streamPort = typedPort.takeIf { scheme in STREAM_SCHEMES }
        val secure = isSecure(form.address)
        val usualPort = if (secure) RTSPS_PORT else brand?.port ?: CameraBrand.DEFAULT_RTSP_PORT
        val port = form.port.toIntOrNull() ?: streamPort ?: usualPort
        val base = rtspBase(host, port, secure)
        edit {
            it.copy(
                form = form.copy(
                    protocol = Protocol.Rtsp,
                    url = base + (brand?.mainPath ?: "/"),
                    previewUrl = brand?.subPath?.let { base + it }.orEmpty(),
                ),
                isAdvanced = true,
                onvif = null,
                errors = emptySet(),
            )
        }
    }

    private val _failures = Channel<ChangeFailure>(Channel.CONFLATED)

    /** What couldn't be stored, to say so. */
    val failures: Flow<ChangeFailure> = _failures.receiveAsFlow()

    /**
     * The new camera, once it's stored. Trying again after its recording or alerts weren't doesn't
     * add it twice, while a form with another address by then is another camera, not to be saved over it.
     */
    private var added: Camera? = null

    fun save() {
        val state = _state.value
        if (state.isSaving) return
        val form = state.form
        // Alerts just turned on are wanted with Vigil closed too: a phone in a pocket is what they're for.
        val alertsTurnedOn = form.motion.alerts && !state.savedForm.motion.alerts
        val source = form.toStreamSource()
        edit { it.copy(isSaving = true) }
        launchCatching(onFailure = { notSaved() }) {
            val result = saveCamera(
                SaveCameraUseCase.Params(
                    id = cameraId ?: added?.takeIf { it.source.url == source.withoutProtectTls().url }?.id,
                    name = state.name,
                    source = source,
                    credentials = Credentials(form.username.trim(), form.password),
                    previewUrl = form.previewUrl,
                    group = form.group,
                    onvif = state.onvif,
                    webPtz = form.webPtz?.takeIf { state.onvif?.supportsPtz != true }?.let { it.copy(url = it.url.trim()) },
                    // Left as it was: alerts are this device's, set below.
                    motion = state.sharedAlerts,
                    orientation = form.orientation,
                    talkLoudness = form.talkLoudness,
                    certificate = form.certificate,
                ),
            )
            when (result) {
                is SaveCameraUseCase.Result.Saved -> {
                    added = result.camera
                    learn()
                    // Each is tried, whatever became of the one before.
                    listOfNotNull(
                        catching { setRecordingMode(result.camera.id, form.recording) },
                        catching { setOwnAlerts(result.camera.id, form.motion) },
                        if (alertsTurnedOn) catching { setWatchInBackground(true) } else null,
                    ).forEach { it.getOrThrow() }
                    edit { it.copy(isSaving = false, isSaved = true) }
                }
                is SaveCameraUseCase.Result.Invalid -> edit { it.copy(isSaving = false, errors = result.errors, refusals = it.refusals + 1) }
            }
        }
    }

    /** Everything typed stays, to try again. */
    private fun notSaved() {
        edit { it.copy(isSaving = false) }
        _failures.trySend(ChangeFailure.NotSaved)
    }

    /**
     * Remembers the paths of a stream the user typed for a camera detection couldn't place, once
     * the preview saw it play, for the next camera of its model.
     */
    private suspend fun learn() {
        val share = _state.value.pathsToShare ?: return
        learnStreamPaths(share.model, share.paths)
    }

    /** Turns the camera through [brand]'s web interface, where it usually is for the camera's address; `null` for none. */
    fun chooseWebPtz(brand: WebPtzBrand?) {
        findingWebControls?.cancel()
        val address = _state.value.cameraAddress
        edit {
            it.copy(
                form = it.form.copy(webPtz = brand?.let { findWebPtz.usual(brand, address) }),
                webPtzSearch = null,
            )
        }
    }

    fun updateWebPtzUrl(url: String) {
        edit { it.copy(form = it.form.copy(webPtz = it.form.webPtz?.copy(url = url))) }
    }

    /** Tries each brand's web interface at the camera's address. */
    fun findWebControls() {
        val form = _state.value.form
        val address = _state.value.cameraAddress
        if (address.isBlank()) return
        findingWebControls?.cancel()
        edit { it.copy(webPtzSearch = WebPtzSearch.Searching) }
        findingWebControls = viewModelScope.launch {
            val found = catching { findWebPtz(address, Credentials(form.username.trim(), form.password)) }.getOrNull()
            edit {
                if (found == null) it.copy(webPtzSearch = WebPtzSearch.NotFound) else it.copy(form = it.form.copy(webPtz = found), webPtzSearch = null)
            }
        }
    }

    /** Where the camera is: the address typed to find it, which may say it's on HTTPS, or its stream's where that's another host. */
    private val CameraEditorUiState.cameraAddress: String
        get() = form.address.takeIf { it.isNotBlank() && hostOf(it) == host } ?: form.url

    fun delete() {
        val id = cameraId ?: return
        launchCatching(onFailure = { _failures.trySend(ChangeFailure.NotDeleted) }) {
            deleteCamera(id)
            edit { it.copy(isSaved = true) }
        }
    }

    /** For a recorder: every channel it found becomes a camera, named after the form's. */
    fun saveAllChannels() {
        val current = _state.value
        if (current.isSaving || current.isSaved) return
        val streams = current.streams.ifEmpty { return }
        edit { it.copy(isSaving = true) }
        launchCatching(onFailure = { notSaved() }) {
            val errors = addChannels(current.name, streams, Credentials(current.form.username.trim(), current.form.password))
            edit { if (errors.isEmpty()) it.copy(isSaving = false, isSaved = true) else it.copy(isSaving = false, errors = errors, refusals = it.refusals + 1) }
        }
    }

    /** A picture of the camera as the form has it, which may not be saved yet. */
    suspend fun picture(): ByteArray? {
        signInSettled()
        return takePicture(camera())
    }

    /** Why the camera's video won't play, as the form has it; `null` if it does. [picture] may be a still it gives apart from it. */
    suspend fun streamProblem(): FeedFailure? {
        signInSettled()
        // A stream detection just played was tested then: once is enough for the camera. One that failed is tried again, as chosen.
        val url = _state.value.form.url.trim()
        val tested = _state.value.selectedStream?.takeIf { it.trial is StreamTrial.Played && it.source.url == url }
        val problem = if (tested != null) null else findStreamProblem(camera())
        if (problem == null && url.isNotEmpty()) edit { if (it.form.url.trim() == url) it.copy(playedUrl = url) else it }
        return problem
    }

    /** Whether the camera has been looked at yet, and with which sign-in last. */
    private var looked = false
    private var lookedWith: Credentials? = null

    /**
     * Waits a while after the sign-in has changed, for a caller that cancels on every change. Each
     * look signs in, and a camera that locks the account after a few refusals would otherwise
     * count every half-typed password.
     */
    private suspend fun signInSettled() {
        val signIn = _state.value.form.credentials
        if (looked && signIn != lookedWith) delay(SIGN_IN_PAUSE)
        looked = true
        lookedWith = signIn
    }

    private fun camera(): Camera {
        val state = _state.value
        val form = state.form
        return Camera(cameraId ?: CameraId("preview"), state.name, form.toStreamSource().withoutProtectTls(), credentials = form.credentials, onvif = state.onvif, certificate = form.certificate)
    }

    private val CameraForm.credentials: Credentials? get() = username.trim().takeIf { it.isNotEmpty() }?.let { Credentials(it, password) }

    private fun CameraForm.toStreamSource(): StreamSource {
        val url = url.trim()
        return when (protocol) {
            Protocol.Mjpeg -> StreamSource.Mjpeg(url)
            Protocol.Rtsp -> StreamSource.Rtsp(url)
            Protocol.Snapshot -> StreamSource.Snapshot(
                url = url,
                refreshInterval = refreshSeconds.toIntOrNull()?.coerceAtLeast(1)?.seconds
                    ?: StreamSource.Snapshot.DEFAULT_REFRESH_INTERVAL,
            )
        }
    }

    /** What finding the camera's stream depends on. */
    private val CameraForm.connection get() = listOf(address, port, username, password)

    @AssistedFactory
    @ManualViewModelAssistedFactoryKey
    @ContributesIntoMap(AppScope::class)
    interface Factory : ManualViewModelAssistedFactory {
        fun create(cameraId: CameraId?, found: DiscoveredDevice?): CameraEditorViewModel
    }
}

/** The host in [address], to compare: its case doesn't count. */
private fun hostOf(address: String): String = hostAndPort(address).first.lowercase()

/** Longer than people pause while typing a password, so the camera is only asked once they're done. */
private val SIGN_IN_PAUSE = 3.seconds

/** The schemes, or none, whose port in a typed address is the stream's. */
private val STREAM_SCHEMES = setOf("", "rtsp", "rtsps")

/**
 * With a pasted address's own sign-in in the fields for it, and out of the address, which shows it.
 * It's newer than what the fields hold: once there, it's gone from the address.
 */
private fun CameraForm.withSignInApart(): CameraForm {
    val pasted = signIn(address) ?: return this
    val scheme = if ("://" in address) address.substringBefore("://") + "://" else ""
    val rest = address.removePrefix(scheme)
    val authority = authority(address)
    return copy(
        address = scheme + authority.substringAfterLast('@') + rest.removePrefix(authority),
        username = pasted.username,
        password = pasted.password.ifEmpty { password },
    )
}

/** The address typed for finding the camera as a stream's: whole if it was one. */
private fun CameraForm.fullAddress(): String? {
    val typed = address.trim()
    val (host, typedPort) = hostAndPort(typed)
    if (host.isBlank()) return null
    if ("://" !in typed) return "rtsp://${urlHost(host)}:${port.toIntOrNull() ?: typedPort ?: CameraBrand.DEFAULT_RTSP_PORT}/"
    val rest = typed.substringAfter("://")
    val authority = authority(typed)
    // An "@" further on may end a password with a "/" in it, which this field would show.
    if ('@' in rest.removePrefix(authority)) return null
    val port = port.takeIf { typedPort == null && it.isNotBlank() }?.let { ":$it" }.orEmpty()
    return typed.substringBefore("://") + "://" + authority + port + rest.removePrefix(authority)
}

/** With this [url], and the protocol its scheme gives away. */
internal fun CameraForm.withUrl(url: String): CameraForm = copy(
    url = url,
    protocol = when {
        url.trim().startsWith("rtsp", ignoreCase = true) -> Protocol.Rtsp
        url.trim().startsWith("http", ignoreCase = true) && protocol == Protocol.Rtsp -> Protocol.Mjpeg
        else -> protocol
    },
)
