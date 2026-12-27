package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraInfo
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DetectedStream
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.OnvifDevice
import io.github.tiper.vigil.domain.model.OnvifUnsupportedException
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.domain.model.Rotation
import io.github.tiper.vigil.domain.model.WebPtz
import io.github.tiper.vigil.domain.model.HTTPS_PORT
import io.github.tiper.vigil.domain.model.WebPtzBrand
import io.github.tiper.vigil.domain.model.byChannel
import io.github.tiper.vigil.domain.model.hostAndPort
import io.github.tiper.vigil.domain.model.isSecure
import io.github.tiper.vigil.domain.model.streams
import io.github.tiper.vigil.domain.model.webUrl
import io.github.tiper.vigil.domain.repository.OnvifRepository
import io.github.tiper.vigil.domain.repository.RtspProbeRepository
import io.github.tiper.vigil.domain.repository.WebPtzRepository
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@Inject
class DiscoverOnvifDevicesUseCase(private val repository: OnvifRepository) {
    val isSupported: Boolean get() = repository.isDiscoverySupported

    /** A camera found both over ONVIF and otherwise is listed once, as the ONVIF device. */
    suspend operator fun invoke(timeout: Duration = 3.seconds): List<DiscoveredDevice> {
        val found = repository.discover(timeout).distinctBy { it.url }
        val onvifHosts = found.filter { it.isOnvif }.map { it.host }.toSet()
        return found.filter { it.isOnvif || it.host !in onvifHosts }.sortedBy { it.name ?: it.url }
    }
}

/**
 * Saves each channel of a recorder (NVR or DVR) as its own camera: "[name] 1", "[name] 2"…, on
 * its main stream with its smaller one for grids, and grouped under [name].
 */
@Inject
class AddCameraChannelsUseCase(private val saveCamera: SaveCameraUseCase, private val rtsp: RtspProbeRepository) {
    /** @return what was wrong with the cameras, if they weren't saved; empty once they are. */
    suspend operator fun invoke(name: String, device: OnvifDevice, credentials: Credentials?): Set<SaveCameraUseCase.ValidationError> =
        invoke(name, device.streams(rtsp.isPlayable), credentials)

    suspend operator fun invoke(name: String, streams: List<DetectedStream>, credentials: Credentials?): Set<SaveCameraUseCase.ValidationError> {
        val group = name.trim()
        if (group.isEmpty()) return setOf(SaveCameraUseCase.ValidationError.BlankName)
        streams.byChannel().forEachIndexed { index, channel ->
            val main = channel.first()
            val sub = channel.firstOrNull { it.isSubStream && it.source::class == main.source::class }
            val result = saveCamera(
                SaveCameraUseCase.Params(
                    id = null,
                    name = "$group ${index + 1}",
                    source = main.source,
                    credentials = credentials,
                    previewUrl = sub?.source?.url,
                    group = group,
                    onvif = main.onvif,
                ),
            )
            if (result is SaveCameraUseCase.Result.Invalid) return result.errors
        }
        return emptySet()
    }
}

/** Turns cameras through ONVIF, or through their web interface where that's set instead. */
@Inject
class PtzUseCase(private val onvif: OnvifRepository, private val web: WebPtzRepository) {
    fun supports(camera: Camera): Boolean = camera.onvifPtz != null || camera.webPtz != null

    /** Whether the camera's lens zooms, which many that turn don't. Web interfaces have no common way to ask, so those are taken to. */
    suspend fun canZoom(camera: Camera): Boolean = camera.onvifPtz?.let { onvif.canZoom(it, camera.credentials) } ?: (camera.webPtz != null)

    /** Whether [canZoom] has to ask the camera itself. */
    fun asksAboutZoom(camera: Camera): Boolean = camera.onvifPtz != null

    /** @param velocity the direction as seen on screen, which a turned picture changes for the camera. */
    suspend fun move(camera: Camera, velocity: PtzVelocity) {
        val toCamera = camera.orientation.toCamera(velocity)
        camera.onvifPtz?.let { return onvif.move(it, camera.credentials, toCamera) }
        camera.webPtz?.let { web.move(it, camera.credentials, toCamera) }
    }

    /**
     * Turns the camera a small [amount] and no further, which most reliably gives a small move.
     *
     * @return whether the camera can; if not, turn it with [move] and [stop] instead.
     */
    suspend fun step(camera: Camera, amount: PtzVelocity): Boolean {
        val binding = camera.onvifPtz ?: return false
        return try {
            onvif.step(binding, camera.credentials, camera.orientation.toCamera(amount))
            true
        } catch (_: OnvifUnsupportedException) {
            false
        }
    }

    suspend fun stop(camera: Camera) {
        camera.onvifPtz?.let { return onvif.stop(it, camera.credentials) }
        camera.webPtz?.let { web.stop(it, camera.credentials) }
    }

    /** The positions saved on the camera, in the camera's order. */
    suspend fun presets(camera: Camera): List<PtzPreset> {
        camera.onvifPtz?.let { return onvif.presets(it, camera.credentials) }
        return camera.webPtz?.let { web.presets(it, camera.credentials) }.orEmpty()
    }

    suspend fun goTo(camera: Camera, preset: PtzPreset) {
        camera.onvifPtz?.let { return onvif.goToPreset(it, camera.credentials, preset) }
        camera.webPtz?.let { web.goToPreset(it, camera.credentials, preset) }
    }

    /** Turns the camera to its home position; only ONVIF has a way to ask, on the cameras [canSavePresets]. */
    suspend fun goHome(camera: Camera) {
        camera.onvifPtz?.let { onvif.goHome(it, camera.credentials) }
    }

    /** Keeps where the camera is pointing as its home position. */
    suspend fun setHome(camera: Camera) {
        camera.onvifPtz?.let { onvif.setHome(it, camera.credentials) }
    }

    /** Whether [save] and [delete] can work: only ONVIF has a way to. */
    fun canSavePresets(camera: Camera): Boolean = camera.onvifPtz != null

    /** Saves where the camera is pointing, on the camera. */
    suspend fun save(camera: Camera, name: String) {
        camera.onvifPtz?.let { onvif.savePreset(it, camera.credentials, name) }
    }

    suspend fun delete(camera: Camera, preset: PtzPreset) {
        camera.onvifPtz?.let { onvif.deletePreset(it, camera.credentials, preset) }
    }

    private val Camera.onvifPtz: OnvifBinding? get() = onvif?.takeIf { it.supportsPtz }
}

/** Restarts cameras through ONVIF, for when one stops behaving. */
@Inject
class RestartCameraUseCase(private val onvif: OnvifRepository) {
    fun supports(camera: Camera): Boolean = camera.onvif != null

    suspend operator fun invoke(camera: Camera) {
        camera.onvif?.let { onvif.restart(it, camera.credentials) }
    }
}

/** What a camera says about itself, and putting its clock right, through ONVIF. */
@Inject
class CameraInfoUseCase(private val onvif: OnvifRepository) {
    fun supports(camera: Camera): Boolean = camera.onvif != null

    suspend operator fun invoke(camera: Camera): CameraInfo = onvif.info(camera.binding, camera.credentials)

    suspend fun setClock(camera: Camera) = onvif.setClock(camera.binding, camera.credentials)

    private val Camera.binding: OnvifBinding get() = onvif ?: throw OnvifUnsupportedException("Not added through ONVIF")

    companion object {
        /** Further off than this, a clock is wrong rather than a request slow on its way. */
        val CLOCK_TOLERANCE = 10.seconds
    }
}

/** Finds which web interface turns a camera, from its address. */
@Inject
class FindWebPtzUseCase(private val repository: WebPtzRepository) {
    /** @param address the camera's address, or any of its URLs. */
    suspend operator fun invoke(address: String, credentials: Credentials?): WebPtz? {
        val web = web(address) ?: return null
        return repository.find(web.host, web.port, web.secure, credentials?.takeIf { it.username.isNotEmpty() })
    }

    /**
     * [brand]'s web interface at the camera's [address]: on the brand's usual port, or on the
     * address's own over HTTPS when it's on HTTPS (on HTTPS's usual port for RTSPS). `null` without an address.
     */
    fun usual(brand: WebPtzBrand, address: String): WebPtz? {
        val web = web(address) ?: return null
        return WebPtz(brand, if (web.secure) webUrl(web.host, web.port ?: HTTPS_PORT, secure = true) else webUrl(web.host, brand.port))
    }

    /**
     * Where a camera's web pages are: [port] only if the address named them, and [secure] when
     * the address is on HTTPS or RTSPS, so the password never leaves TLS.
     */
    private data class WebPages(val host: String, val port: Int?, val secure: Boolean)

    private fun web(address: String): WebPages? {
        val (host, port) = hostAndPort(address)
        if (host.isBlank()) return null
        val scheme = address.trim().substringBefore("://", "").lowercase()
        // An RTSP port is no use for the web pages.
        return WebPages(host, port.takeIf { scheme == "http" || scheme == "https" }, isSecure(address))
    }
}

/** Undoes the picture's mirror, then its rotation (counter-clockwise, with tilt pointing up). */
fun PictureOrientation.toCamera(onScreen: PtzVelocity): PtzVelocity {
    val pan = if (mirrored) -onScreen.pan else onScreen.pan
    val tilt = onScreen.tilt
    val (cameraPan, cameraTilt) = when (rotation) {
        Rotation.None -> pan to tilt
        Rotation.Quarter -> -tilt to pan
        Rotation.Half -> -pan to -tilt
        Rotation.ThreeQuarters -> tilt to -pan
    }
    // Adding zero turns -0 into 0.
    return onScreen.copy(pan = cameraPan + 0f, tilt = cameraTilt + 0f)
}
