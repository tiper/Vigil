package io.github.tiper.vigil.data.local

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.MotionSensitivity
import io.github.tiper.vigil.domain.model.MotionSettings
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.Rotation
import io.github.tiper.vigil.domain.model.SoundSensitivity
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.TalkLoudness
import io.github.tiper.vigil.domain.model.WebPtz
import io.github.tiper.vigil.domain.model.WebPtzBrand
import kotlin.time.Duration.Companion.milliseconds
import kotlin.uuid.Uuid
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class CameraEntity(
    val id: String,
    val name: String,
    val protocol: Protocol,
    val url: String,
    /** The lighter stream for grids, in the same [protocol]. */
    val previewUrl: String? = null,
    val username: String? = null,
    val password: String? = null,
    val refreshIntervalMs: Long? = null,
    val group: String? = null,
    val onvif: Onvif? = null,
    val webPtz: WebPtz? = null,
    val motion: Motion? = null,
    val orientation: Orientation? = null,
    val talkLoudness: String? = null,
    val certificate: String? = null,
) {
    /**
     * Whether [id] is written as Vigil writes the ones it makes. Ids name files and keys and are
     * compared as text, so a camera from outside, in a backup or from a paired device, is only
     * taken with such an id.
     */
    val hasVigilId: Boolean get() = Uuid.parseHexDashOrNull(id)?.toString() == id

    @Serializable
    data class Motion(
        val enabled: Boolean,
        val sensitivity: MotionSensitivity = MotionSensitivity.Medium,
        val ignored: Set<Int> = emptySet(),
        /** How older versions said to leave plain motion out. */
        val namedOnly: Boolean = false,
        val alertFor: Set<Detection> = emptySet(),
        val clips: Boolean = false,
        val sound: SoundSensitivity? = null,
    )

    /** [rotation] in degrees, clockwise. */
    @Serializable
    data class Orientation(val rotation: Int = 0, val mirrored: Boolean = false)

    @Serializable
    data class Onvif(val deviceServiceUrl: String, val profileToken: String, val supportsPtz: Boolean = false)

    @Serializable
    data class WebPtz(val brand: WebPtzBrand, val url: String)

    @Serializable
    enum class Protocol {
        @SerialName("mjpeg") Mjpeg,
        @SerialName("snapshot") Snapshot,
        @SerialName("rtsp") Rtsp,
    }
}

internal fun CameraEntity.toDomain() = withCredentialsOutOfUrls().run {
    Camera(
        id = CameraId(id),
        name = name,
        source = source(url),
        preview = previewUrl?.let(::source),
        credentials = username?.let { Credentials(it, password.orEmpty()) },
        group = group,
        onvif = onvif?.let { OnvifBinding(it.deviceServiceUrl, it.profileToken, it.supportsPtz) },
        webPtz = webPtz?.let { WebPtz(it.brand, it.url) },
        motion = motion?.toDomain() ?: MotionSettings(),
        orientation = orientation?.let { entity ->
            PictureOrientation(Rotation.entries.firstOrNull { it.degrees == entity.rotation } ?: Rotation.None, entity.mirrored)
        } ?: PictureOrientation(),
        talkLoudness = TalkLoudness.entries.firstOrNull { it.name == talkLoudness } ?: TalkLoudness.Normal,
        certificate = certificate,
    )
}

internal fun CameraEntity.Motion.toDomain() =
    MotionSettings(enabled, sensitivity, ignored, alertFor.ifEmpty { if (namedOnly) Detection.named.toSet() else emptySet() }, clips, sound)

internal fun MotionSettings.toEntity() = CameraEntity.Motion(enabled, sensitivity, ignored, alertFor = alertFor, clips = clips, sound = sound)

private fun CameraEntity.source(url: String) = when (protocol) {
    CameraEntity.Protocol.Mjpeg -> StreamSource.Mjpeg(url)
    CameraEntity.Protocol.Rtsp -> StreamSource.Rtsp(url)
    CameraEntity.Protocol.Snapshot -> StreamSource.Snapshot(
        url = url,
        refreshInterval = refreshIntervalMs?.milliseconds ?: StreamSource.Snapshot.DEFAULT_REFRESH_INTERVAL,
    )
}

internal fun Camera.toEntity() = CameraEntity(
    id = id.value,
    name = name,
    protocol = when (source) {
        is StreamSource.Mjpeg -> CameraEntity.Protocol.Mjpeg
        is StreamSource.Snapshot -> CameraEntity.Protocol.Snapshot
        is StreamSource.Rtsp -> CameraEntity.Protocol.Rtsp
    },
    url = source.url,
    previewUrl = preview?.url,
    username = credentials?.username,
    password = credentials?.password,
    refreshIntervalMs = (source as? StreamSource.Snapshot)?.refreshInterval?.inWholeMilliseconds,
    group = group,
    onvif = onvif?.let { CameraEntity.Onvif(it.deviceServiceUrl, it.profileToken, it.supportsPtz) },
    webPtz = webPtz?.let { CameraEntity.WebPtz(it.brand, it.url) },
    motion = motion.takeIf { it != MotionSettings() }?.toEntity(),
    orientation = orientation.takeIf { it != PictureOrientation() }?.let { CameraEntity.Orientation(it.rotation.degrees, it.mirrored) },
    talkLoudness = talkLoudness.takeIf { it != TalkLoudness.Normal }?.name,
    certificate = certificate,
)
