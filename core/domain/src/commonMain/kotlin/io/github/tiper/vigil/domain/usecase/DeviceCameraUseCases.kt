package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DeviceCameraSettings
import io.github.tiper.vigil.domain.model.DeviceCameraStatus
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.deviceCameraAddress
import io.github.tiper.vigil.domain.model.deviceCameraOnvif
import io.github.tiper.vigil.domain.model.deviceCameraPreviewAddress
import io.github.tiper.vigil.domain.model.interruptionSeen
import io.github.tiper.vigil.domain.model.isValidDeviceCameraSignIn
import io.github.tiper.vigil.domain.repository.CameraRepository
import io.github.tiper.vigil.domain.repository.DeviceCameraRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest

@Inject
class ObserveDeviceCameraUseCase(private val repository: DeviceCameraRepository) {
    operator fun invoke(): Flow<DeviceCameraSettings> = repository.observeSettings()

    val status: StateFlow<DeviceCameraStatus> get() = repository.status

    /** What this device sees, to aim it by. */
    suspend fun picture(): ByteArray? = repository.picture()
}

@Inject
class UpdateDeviceCameraUseCase(private val repository: DeviceCameraRepository) {
    /** What interrupted the camera goes with it when it's turned off: it says nothing of the next time it's on. */
    suspend operator fun invoke(transform: (DeviceCameraSettings) -> DeviceCameraSettings) = repository.update { settings ->
        transform(settings).let { if (it.enabled) it else it.interruptionSeen() }
    }

    /** Changes what viewers sign in with; `false`, changing nothing, if [credentials] won't do. */
    suspend fun signIn(credentials: Credentials): Boolean {
        if (!isValidDeviceCameraSignIn(credentials)) return false
        repository.update { it.copy(credentials = credentials) }
        return true
    }

    suspend fun newPassword() = repository.newPassword()
}

/** Told by whatever runs the camera on this platform how it's going. */
@Inject
class ReportDeviceCameraUseCase(private val repository: DeviceCameraRepository) {
    operator fun invoke(status: DeviceCameraStatus) = repository.report(status)

    /** Lets the user see what the camera does, through [take], until this is cancelled. */
    suspend fun offerPictures(take: suspend () -> ByteArray?): Nothing = repository.offerPictures(take)
}

/**
 * Puts this device among the cameras, which sync then shows on every paired device, and keeps its
 * address and sign-in there right as they change.
 */
@Inject
class AnnounceDeviceCameraUseCase(
    private val repository: DeviceCameraRepository,
    private val cameras: CameraRepository,
) {
    /**
     * @param address where the stream is now, from [io.github.tiper.vigil.domain.model.deviceCameraAddress].
     * @param preview where its stream for grids is, smaller where it can make both at once; every
     * device paired with this one is told, so none of them decodes the whole picture for a tile
     * when it needn't.
     * @param name what to call the camera when it's new. One that's there keeps its name, and
     * whatever else was set up for it on any device.
     * @param onvif where its ONVIF side is, from [io.github.tiper.vigil.domain.model.deviceCameraOnvif]:
     * viewers subscribe to what it hears there.
     */
    suspend operator fun invoke(address: String, preview: String, name: String, onvif: OnvifBinding? = null) {
        val settings = repository.observeSettings().first()
        val known = cameras.observeCamera(settings.cameraId).first()
        val camera = (known ?: Camera(settings.cameraId, name, StreamSource.Rtsp(address)))
            .copy(source = StreamSource.Rtsp(address), preview = StreamSource.Rtsp(preview), credentials = settings.credentials, onvif = onvif ?: known?.onvif)
        // Saving what's already there would still count as an edit, newer than a paired device's.
        if (camera != known) cameras.save(camera)
    }

    /**
     * Keeps this device among the cameras while [hosts] says where it streams from, `null` while it
     * doesn't. Sync can bring back an older copy of it, or its removal, from a device that had
     * it before pairing: this device is what knows its address and sign-in, so it puts them right.
     * Taking it out for good is turning the camera off here.
     *
     * @param name what to call it when it's new.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    suspend fun keep(hosts: Flow<String?>, name: String) {
        val settings = repository.observeSettings()
        combine(hosts, settings, settings.flatMapLatest { cameras.observeCamera(it.cameraId) }) { host, _, _ -> host }
            .filterNotNull()
            // Where it can't be saved for now, the camera goes on, and the next change tries again.
            .collect { host -> catching { invoke(deviceCameraAddress(host), deviceCameraPreviewAddress(host), name, deviceCameraOnvif(host)) } }
    }

    /** Takes this device out of the cameras, everywhere. */
    suspend fun withdraw() {
        val id = repository.observeSettings().first().cameraId
        if (cameras.observeCamera(id).first() != null) cameras.delete(id)
    }
}
