package io.github.tiper.vigil.domain.model

import kotlin.time.Duration

/**
 * A camera found on the network: an ONVIF device by WS-Discovery, with [url] its device service,
 * one announcing just RTSP over mDNS, with [url] `rtsp://host:port`, or a Hikvision found by its
 * own discovery, with [url] `rtsp://host`.
 *
 * @param needsActivation whether it has no password yet, and streams nothing until it's given one
 *   on its web page or with its maker's app.
 */
data class DiscoveredDevice(
    val url: String,
    val name: String? = null,
    val hardware: String? = null,
    val needsActivation: Boolean = false,
) {
    val isOnvif: Boolean get() = !url.startsWith("rtsp://")

    /** What adding it speaks: ONVIF, which offers its streams, or a bare RTSP stream. */
    val protocol: String get() = if (isOnvif) "ONVIF" else "RTSP"

    /** [url]'s host, with any port. */
    val authority: String get() = url.substringAfter("://").substringBefore('/')

    val host: String get() = hostAndPort(url).first
}

data class OnvifDevice(
    val deviceServiceUrl: String,
    val manufacturer: String?,
    val model: String?,
    val profiles: List<OnvifProfile>,
    val firmware: String? = null,
)

/** A media profile: one encoder configuration the camera can stream. */
data class OnvifProfile(
    val token: String,
    val name: String,
    val width: Int?,
    val height: Int?,
    val rtspUrl: String?,
    val snapshotUrl: String?,
    val supportsPtz: Boolean,
    /** The camera input it shows; a recorder (NVR/DVR) has one per channel. `null` if the device didn't say. */
    val videoSource: String? = null,
    /** How its video is encoded, as the camera names it: "H264", "JPEG"…; `null` if it didn't say. */
    val encoding: String? = null,
    /** The sign-in the camera put in [rtspUrl] or, without one, [snapshotUrl], which are both kept without it. */
    val credentials: Credentials? = null,
) {
    /** Whether Vigil plays its video, as far as the camera said: one that didn't is given the benefit of the doubt. */
    val isVideoPlayable: Boolean get() = encoding == null || encoding.uppercase() in PLAYABLE

    private companion object {
        val PLAYABLE = setOf("H264", "H265", "HEVC")
    }
}

/** Links a saved camera back to its ONVIF device and profile. */
data class OnvifBinding(
    val deviceServiceUrl: String,
    val profileToken: String,
    val supportsPtz: Boolean,
)

/** What a camera says about itself, each `null` where it doesn't. */
data class CameraInfo(
    val manufacturer: String?,
    val model: String?,
    val firmware: String?,
    val serialNumber: String?,
    val hardwareId: String?,
    /** The host Vigil reaches it at. */
    val address: String,
    /** Its clock minus ours, to the second. */
    val clockOffset: Duration?,
)

/** Pan/tilt/zoom velocities in the ONVIF generic space, each in -1..1. */
data class PtzVelocity(val pan: Float = 0f, val tilt: Float = 0f, val zoom: Float = 0f)

/** A position saved on the camera, which it can turn back to. */
data class PtzPreset(val token: String, val name: String)

/** The device rejected the credentials (or required some and none were given). */
class OnvifUnauthorizedException(message: String? = null) : Exception(message)

/** The device doesn't offer what was asked of it, such as events. */
class OnvifUnsupportedException(message: String? = null) : Exception(message)
