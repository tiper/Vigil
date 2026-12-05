package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.data.platform.IoDispatcher
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraControls
import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.DeviceCameraParameters
import io.github.tiper.vigil.domain.model.LightLevel
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.repository.CameraControlsRepository
import io.github.tiper.vigil.rtsp.RtspClient
import io.github.tiper.vigil.rtsp.RtspConnector
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Asks over RTSP, where a Vigil camera keeps them: see [DeviceCameraParameters]. */
@Inject
@ContributesBinding(AppScope::class)
internal class DefaultCameraControlsRepository(
    private val connector: RtspConnector?,
    @param:IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : CameraControlsRepository {
    override suspend fun controls(camera: Camera): CameraControls {
        val client = rtsp(camera) ?: return CameraControls.None
        // Most cameras know none of these, and some don't answer at all.
        val parameters = catching {
            withTimeoutOrNull(TIMEOUT) { withContext(ioDispatcher) { client.parameters(DeviceCameraParameters.LIGHT, DeviceCameraParameters.BRIGHTNESS, DeviceCameraParameters.LENS, DeviceCameraParameters.MODE, DeviceCameraParameters.MODES) } }
        }.getOrNull().orEmpty()
        return DeviceCameraParameters.controls(parameters)
    }

    override suspend fun setLight(camera: Camera, on: Boolean) = set(camera, DeviceCameraParameters.LIGHT, DeviceCameraParameters.light(on))

    override suspend fun setLightLevel(camera: Camera, level: LightLevel) =
        set(camera, DeviceCameraParameters.BRIGHTNESS, DeviceCameraParameters.brightness(level))

    override suspend fun setLens(camera: Camera, lens: DeviceCameraLens) = set(camera, DeviceCameraParameters.LENS, DeviceCameraParameters.lens(lens))

    override suspend fun setMode(camera: Camera, mode: DeviceCameraMode) = set(camera, DeviceCameraParameters.MODE, DeviceCameraParameters.mode(mode))

    private suspend fun set(camera: Camera, name: String, value: String) {
        val client = checkNotNull(rtsp(camera)) { "Not an RTSP camera" }
        withContext(ioDispatcher) { client.setParameter(name, value) }
    }

    private fun rtsp(camera: Camera): RtspClient? {
        val source = camera.source as? StreamSource.Rtsp ?: return null
        return RtspClient(
            source.url,
            camera.credentials?.username,
            camera.credentials?.password,
            connector ?: return null,
            timeout = TIMEOUT,
            certificate = camera.certificate,
        )
    }

    private companion object {
        val TIMEOUT = 5.seconds
    }
}
