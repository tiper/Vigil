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
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.StreamTrial
import io.github.tiper.vigil.domain.model.WebPtzBrand
import io.github.tiper.vigil.domain.model.authority
import io.github.tiper.vigil.domain.model.groups
import io.github.tiper.vigil.domain.model.hostAndPort
import io.github.tiper.vigil.domain.model.isSecure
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
    detectStreams: DetectCameraStreamsUseCase,
    private val addChannels: AddCameraChannelsUseCase,
    findWebPtz: FindWebPtzUseCase,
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

    private val streamSearch = StreamSearch(viewModelScope, state, ::edit, detectStreams, found)
    private val webControls = WebControlsFinder(viewModelScope, state, ::edit, findWebPtz)

    init {
        if (cameraId != null) {
            viewModelScope.launch {
                val camera = observeCamera(cameraId).first()
                val recording = observeRecordingMode(cameraId).first()
                val alerts = camera?.let { observeOwnAlerts(it).first() }
                edit {
                    if (camera == null) it.copy(isLoading = false)
                    // The stored address is the one a move to HTTPS or RTSPS is told from. Compared with as
                    // it's shown, so just opening the editor isn't an unsaved change.
                    else camera.toForm(recording, alerts ?: camera.motion).let { form ->
                        it.copy(form = form, savedForm = form, sharedAlerts = camera.motion, isLoading = false, onvif = camera.onvif).recordingWhatItCan().let { loaded -> loaded.copy(savedForm = loaded.form) }
                    }
                }
            }
        }
    }

    init {
        viewModelScope.launch {
            // Asked again only when the camera's ONVIF device changes, with the sign-in the form has then.
            _state.map { it.onvifInUse }.distinctUntilChanged().collectLatest { binding ->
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
     * Another host in the address in use, or its move to or from TLS, ends a search for web controls,
     * which asks by the address before. A stored camera moved to another host leaves its stream for
     * grids and web controls on its old host, so they don't get its password there, and one moved to
     * RTSPS or HTTPS leaves those on plain RTSP or HTTP, which would send it in the clear. Putting the
     * address back brings back what the move left, unless it was set by hand since. While adding,
     * it's another camera: what came with the first one goes.
     */
    private fun CameraEditorUiState.forgettingTheCameraBefore(before: CameraEditorUiState): CameraEditorUiState {
        // A setting changed since is what the camera keeps.
        val leftPreview = leftPreviewUrl.takeIf { form.previewUrl == before.form.previewUrl }
        val leftWeb = leftWebPtz.takeIf { form.webPtz == before.form.webPtz }
        if (host == before.host && movedToTls == before.movedToTls) {
            val left = copy(leftPreviewUrl = leftPreview, leftWebPtz = leftWeb)
            if (isSecure(form.url) == isSecure(before.form.url)) return left
            // Off TLS too: the search asked by the address's scheme before.
            webControls.cancel()
            return left.copy(webPtzSearch = null)
        }
        webControls.cancel()
        if (!isNew) {
            val stored = hostOf(savedForm.url)
            fun usable(url: String) = !(movedToAnotherHost && hostOf(url) == stored) && !(movedToTls && !isSecure(url))
            val preview = form.previewUrl.takeIf { it.isNotBlank() } ?: leftPreview
            val webPtz = form.webPtz ?: leftWeb
            return copy(
                form = form.copy(previewUrl = preview?.takeIf(::usable).orEmpty(), webPtz = webPtz?.takeIf { usable(it.url) }),
                leftPreviewUrl = preview?.takeUnless(::usable),
                leftWebPtz = webPtz?.takeUnless { usable(it.url) },
                webPtzSearch = null,
            )
        }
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

    /**
     * Recording on motion where motion can't be spotted, after a change of protocol or address, stops,
     * and starts again once it can, unless recording was chosen since.
     */
    private fun CameraEditorUiState.recordingWhatItCan(): CameraEditorUiState = when {
        form.recording == RecordingMode.Motion && !canSpotMotion -> copy(form = form.copy(recording = RecordingMode.Off), motionRecordingStopped = true)
        motionRecordingStopped && canSpotMotion -> copy(form = form.copy(recording = RecordingMode.Motion), motionRecordingStopped = false)
        else -> this
    }

    fun updateForm(transform: (CameraForm) -> CameraForm) {
        edit { state ->
            val form = transform(state.form).keepingMotionAndRecordingTogether(state.form)
            // Recording set by hand is what the camera keeps.
            val stopped = state.motionRecordingStopped && form.recording == state.form.recording
            if (state.isAdvanced || form.connection == state.form.connection) {
                state.copy(form = form, errors = emptySet(), motionRecordingStopped = stopped)
            } else {
                // What was found belongs to the old address or sign-in.
                streamSearch.cancel()
                state.copy(
                    form = form.copy(url = "", previewUrl = ""),
                    errors = emptySet(),
                    isDetecting = false,
                    trying = null,
                    motionRecordingStopped = stopped,
                ).withoutWhatWasFound()
            }
        }
    }

    /**
     * Recording as chosen in its chooser. A choice, even of the mode already shown, is what the
     * camera keeps: recording on motion that was stopped doesn't start again by itself after it.
     */
    fun chooseRecording(mode: RecordingMode) {
        updateForm { it.copy(recording = mode) }
        edit { it.copy(motionRecordingStopped = false) }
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
    fun findAnother() = streamSearch.findAnother()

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

    fun detect() = streamSearch.detect()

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

    /** Gives up the search under way, leaving what's in the form. */
    fun stopDetecting() = streamSearch.stop()

    fun selectStream(stream: DetectedStream) = streamSearch.select(stream)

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
                    onvif = state.onvifInUse,
                    webPtz = form.webPtz?.takeIf { state.onvifInUse?.supportsPtz != true }?.let { it.copy(url = it.url.trim()) },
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
    fun chooseWebPtz(brand: WebPtzBrand?) = webControls.choose(brand)

    fun updateWebPtzUrl(url: String) = webControls.updateUrl(url)

    /** Tries each brand's web interface at the camera's address. */
    fun findWebControls() = webControls.find()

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
        return Camera(cameraId ?: CameraId("preview"), state.name, form.toStreamSource().withoutProtectTls(), credentials = form.credentials, onvif = state.onvifInUse, certificate = form.certificate)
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
internal fun hostOf(address: String): String = hostAndPort(address).first.lowercase()

/** The host of the address in use: the one typed to find the camera, or the full one where that's edited or the only one. */
internal val CameraEditorUiState.host: String get() = hostOf(if (isAdvanced || form.address.isBlank()) form.url else form.address)

/** Longer than people pause while typing a password, so the camera is only asked once they're done. */
private val SIGN_IN_PAUSE = 3.seconds

/** The schemes, or none, whose port in a typed address is the stream's. */
private val STREAM_SCHEMES = setOf("", "rtsp", "rtsps")

/**
 * With a pasted address's own sign-in in the fields for it, and out of the address, which shows it.
 * It's newer than what the fields hold: once there, it's gone from the address.
 */
internal fun CameraForm.withSignInApart(): CameraForm {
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
