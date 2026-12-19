package io.github.tiper.vigil.domain.model

import kotlin.jvm.JvmInline

@JvmInline
value class CameraId(val value: String)

data class Camera(
    val id: CameraId,
    val name: String,
    val source: StreamSource,
    /**
     * A lighter stream of the same camera for grids, such as its sub-stream; `null` to show
     * [source] everywhere. Full screen always shows [source].
     */
    val preview: StreamSource? = null,
    val credentials: Credentials? = null,
    /** Optional label used to filter the camera list, e.g. "Outside". */
    val group: String? = null,
    /** Set when the camera was added through ONVIF; enables PTZ. */
    val onvif: OnvifBinding? = null,
    /** Turns the camera through its web interface instead, for cameras without ONVIF PTZ. */
    val webPtz: WebPtz? = null,
    val motion: MotionSettings = MotionSettings(),
    val orientation: PictureOrientation = PictureOrientation(),
    val talkLoudness: TalkLoudness = TalkLoudness.Normal,
    /** The SHA-256 of the certificate the user trusted for this `rtsps://` camera, in hex; `null` to go by what the device trusts. */
    val certificate: String? = null,
)

/** What makes one connection to a camera: renaming or regrouping it must not reconnect. */
data class CameraStream(val source: StreamSource, val credentials: Credentials?, val certificate: String? = null)

val Camera.stream: CameraStream get() = CameraStream(source, credentials, certificate)

/**
 * The lighter stream grids show: [Camera.preview], or for a phone running Vigil as a camera its
 * own one for grids, however the camera was added here: smaller, or the whole one where the phone
 * can't make both at once.
 */
val Camera.gridSource: StreamSource?
    get() = preview ?: (source as? StreamSource.Rtsp)?.url
        ?.takeIf { isDeviceCameraAddress(it) && hostAndPort(it).second == DEVICE_CAMERA_PORT }
        ?.let { StreamSource.Rtsp(deviceCameraPreviewAddress(hostAndPort(it).first)) }

/** This camera as grids show it: on its [gridSource] when it has one. */
fun Camera.forPreview(): Camera = gridSource?.let { copy(source = it, preview = null) } ?: this

data class Credentials(
    val username: String,
    val password: String,
)

/**
 * The groups these cameras are in: in [order], and after it, by name, the ones it doesn't have. A
 * blank one isn't a group: there'd be nothing to read on its tab.
 */
fun List<Camera>.groups(order: List<String>): List<String> {
    val byName = mapNotNull { it.group?.takeIf(String::isNotBlank) }.distinct().sortedBy { it.lowercase() }
    return order.filter { it in byName } + (byName - order)
}
