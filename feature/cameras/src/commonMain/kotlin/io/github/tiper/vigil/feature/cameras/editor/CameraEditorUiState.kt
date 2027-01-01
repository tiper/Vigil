package io.github.tiper.vigil.feature.cameras.editor

import io.github.tiper.vigil.domain.model.BackgroundRecording
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.CameraModel
import io.github.tiper.vigil.domain.model.DetectedStream
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.MotionSettings
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.RecordingMode
import io.github.tiper.vigil.domain.model.StreamDetection
import io.github.tiper.vigil.domain.model.StreamPaths
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.TalkLoudness
import io.github.tiper.vigil.domain.model.WebPtz
import io.github.tiper.vigil.domain.model.canSpotMotion
import io.github.tiper.vigil.domain.model.isDeviceCameraAddress
import io.github.tiper.vigil.domain.model.isSecure
import io.github.tiper.vigil.domain.model.isWorking
import io.github.tiper.vigil.domain.usecase.SaveCameraUseCase.ValidationError

data class CameraEditorUiState(
    val isNew: Boolean = true,
    val form: CameraForm = CameraForm(),
    /**
     * The form as it opened, to tell whether there's anything to lose by leaving. Its address is
     * the one a move to HTTPS or RTSPS is told from.
     */
    val savedForm: CameraForm = form,
    /** Whether motion can be spotted in a camera that sends only video. */
    val spotsMotionInVideo: Boolean = false,
    /** The alert settings cameras used to share, which the camera keeps as they were: this device's go apart. */
    val sharedAlerts: MotionSettings = MotionSettings(),
    /** Whether this device can listen to a camera's sound for alerts. */
    val hearsSound: Boolean = false,
    val savesClips: Boolean = false,
    /** When this device can record cameras by itself; `null` if it can't. */
    val recordsBy: BackgroundRecording? = null,
    /** Waiting for a stored camera to fill the form. */
    val isLoading: Boolean = false,
    val errors: Set<ValidationError> = emptySet(),
    /** How many times saving was refused, so that the same mistake is pointed out again. */
    val refusals: Int = 0,
    val isSaving: Boolean = false,
    val isSaved: Boolean = false,
    /** New cameras start from their IP address; existing ones, and anyone who asks, edit the full stream URL. */
    val isAdvanced: Boolean = !isNew,
    val isDetecting: Boolean = false,
    /** While detecting, which of the streams found so far is being tried, and how many there are. */
    val trying: Trying? = null,
    val detection: StreamDetection? = null,
    val selectedStream: DetectedStream? = null,
    /** What Vigil would call the camera, until the user calls it something. */
    val suggestedName: String? = null,
    /** Names other cameras have, so as not to offer them again. */
    val takenNames: Set<String> = emptySet(),
    /** Groups other cameras are in. */
    val groups: List<String> = emptyList(),
    /**
     * The streams detection looked for and couldn't find, so their fields were left for the
     * user rather than filled with a guess.
     */
    val unfound: Set<StreamRole> = emptySet(),
    /** The address of the last stream the preview saw play, as the form had it then. */
    val playedUrl: String? = null,
    /**
     * The camera's ONVIF device, kept from the stored camera so editing the form doesn't unlink it.
     * Anything that talks to the camera reads [onvifInUse] instead.
     */
    val onvif: OnvifBinding? = null,
    /** What the camera can tell apart from plain motion, to choose what alerts from. */
    val detectionKinds: List<Detection> = emptyList(),
    /** Looking for the camera's web controls, or found none. */
    val webPtzSearch: WebPtzSearch? = null,
    /** Whether recording on motion was stopped only because motion couldn't be spotted, to start again once it can. */
    val motionRecordingStopped: Boolean = false,
    /** The stream for grids that moving a stored camera's address left out, to bring back if the address is put back, unless the field is changed first. */
    val leftPreviewUrl: String? = null,
    /** The web controls that moving a stored camera's address left out, to bring back if the address is put back, unless the field is changed first. */
    val leftWebPtz: WebPtz? = null,
) {
    val hasChanges: Boolean get() = form != savedForm

    /** Whether there's a camera to save: a new one has to be found first. */
    val isConnected: Boolean get() = isAdvanced || selectedStream != null || form.url.isNotBlank()

    /** Whether a new camera was found by its address, with a stream to show, so that all it needs is a name. */
    val isFound: Boolean get() = isNew && !isAdvanced && streams.any { it.isWorking }

    /** What the camera will be called. */
    val name: String get() = form.name.ifBlank { suggestedName.orEmpty() }

    /** The streams found, if any. */
    val streams: List<DetectedStream> get() = (detection as? StreamDetection.Found)?.streams.orEmpty()

    /** Whether to say, under the stream's field, that it couldn't be found. */
    fun isMissing(role: StreamRole): Boolean = role in unfound && when (role) {
        StreamRole.FullScreen -> form.url.isBlank()
        StreamRole.Grids -> form.previewUrl.isBlank()
    }

    /**
     * The camera's stream paths, to share for others with its model, once the preview saw them
     * play: `null` until then, for streams detection finds by itself, or when the camera didn't say what it is.
     */
    val pathsToShare: PathsToShare?
        get() {
            val model = model?.takeIf { it.isKnown } ?: return null
            val url = form.url.trim()
            if (form.protocol != Protocol.Rtsp || url.isEmpty() || url != playedUrl) return null
            // What detection found, it finds again by itself.
            if (streams.any { it.source.url == url && it.isWorking }) return null
            return StreamPaths.of(form.url, form.previewUrl, Credentials(form.username.trim(), form.password))?.let { PathsToShare(model, it) }
        }

    /** What detection learned the camera is, if it said. */
    val model: CameraModel? get() = detection?.model

    /**
     * The camera's ONVIF device, as it's used and saved. One on plain HTTP goes while a stored camera's
     * address is moved to HTTPS or RTSPS, as it would send the password in the clear, and one on
     * another host goes while the address is moved to a new host, as it would send the password
     * there. Either comes back if the address does, and recording on motion with it.
     */
    val onvifInUse: OnvifBinding?
        get() = onvif?.takeUnless {
            (movedToTls && !isSecure(it.deviceServiceUrl)) || (movedToAnotherHost && hostOf(it.deviceServiceUrl) != host)
        }

    /** Whether a stored camera's address is being moved from plain RTSP or HTTP to RTSPS or HTTPS. */
    internal val movedToTls: Boolean get() = !isNew && !isSecure(savedForm.url) && isSecure(form.url)

    /** Whether a stored camera's address is being moved to another host. */
    internal val movedToAnotherHost: Boolean get() = !isNew && host != hostOf(savedForm.url)

    /** Whether motion can be spotted on the camera as the form has it. */
    val canSpotMotion: Boolean
        get() = canSpotMotion(hasEvents = onvifInUse != null, isVideo = form.protocol == Protocol.Rtsp, decodesVideo = spotsMotionInVideo)

    /** Whether it's a phone running Vigil as a camera, which has no rotation or web controls to set up. */
    val isVigilCamera: Boolean
        get() = form.protocol == Protocol.Rtsp && isDeviceCameraAddress(form.url)

    /** Whether the camera as the form has it can be listened to: only RTSP streams carry sound. */
    val canHearSound: Boolean
        get() = hearsSound && form.protocol == Protocol.Rtsp
}

/** Without what the search found: it belongs to the address and sign-in it was made with. */
internal fun CameraEditorUiState.withoutWhatWasFound(): CameraEditorUiState =
    copy(detection = null, selectedStream = null, onvif = null, unfound = emptySet())

enum class WebPtzSearch { Searching, NotFound }

/** A camera's stream [paths], and what it is, to share for others with its [model]. */
data class PathsToShare(val model: CameraModel, val paths: StreamPaths)

/** A camera's two streams: the one shown full screen, and a smaller one for grids. */
enum class StreamRole { FullScreen, Grids }

enum class Protocol(val label: String, val urlHint: String) {
    Mjpeg("MJPEG", "http://192.168.1.20/video.cgi"),
    Snapshot("JPEG", "http://192.168.1.20/snapshot.jpg"),
    Rtsp("RTSP", "rtsp://192.168.1.20:554/stream1"),
}

data class CameraForm(
    /** As the user typed it; blank to leave it at the one suggested. */
    val name: String = "",
    val protocol: Protocol = Protocol.Mjpeg,
    val url: String = "",
    /** A lighter stream for grids, such as the camera's sub-stream; blank for none. */
    val previewUrl: String = "",
    /** The camera's IP address or host name, for finding its stream. */
    val address: String = "",
    val port: String = "",
    val username: String = "",
    val password: String = "",
    val group: String = "",
    /** This device's alert settings for the camera: never shared, each device asks for its own. */
    val motion: MotionSettings = MotionSettings(),
    /** Whether this device records the camera by itself. Kept on this device, apart from the camera. */
    val recording: RecordingMode = RecordingMode.Off,
    val orientation: PictureOrientation = PictureOrientation(),
    val talkLoudness: TalkLoudness = TalkLoudness.Normal,
    val webPtz: WebPtz? = null,
    val certificate: String? = null,
    val refreshSeconds: String = StreamSource.Snapshot.DEFAULT_REFRESH_INTERVAL.inWholeSeconds.toString(),
)

internal val StreamSource.protocol: Protocol
    get() = when (this) {
        is StreamSource.Mjpeg -> Protocol.Mjpeg
        is StreamSource.Snapshot -> Protocol.Snapshot
        is StreamSource.Rtsp -> Protocol.Rtsp
    }

internal fun Camera.toForm(recording: RecordingMode, alerts: MotionSettings = motion) = CameraForm(
    recording = recording,
    name = name,
    protocol = source.protocol,
    url = source.url,
    previewUrl = preview?.url.orEmpty(),
    username = credentials?.username.orEmpty(),
    password = credentials?.password.orEmpty(),
    group = group.orEmpty(),
    motion = alerts,
    orientation = orientation,
    talkLoudness = talkLoudness,
    webPtz = webPtz,
    certificate = certificate,
    refreshSeconds = ((source as? StreamSource.Snapshot)?.refreshInterval ?: StreamSource.Snapshot.DEFAULT_REFRESH_INTERVAL)
        .inWholeSeconds.toString(),
)

/** Stream [number], counting from 1, of [of]. */
data class Trying(val number: Int, val of: Int)
