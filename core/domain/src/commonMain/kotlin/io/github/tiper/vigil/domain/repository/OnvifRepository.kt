package io.github.tiper.vigil.domain.repository

import io.github.tiper.vigil.domain.model.CameraInfo
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.OnvifDevice
import io.github.tiper.vigil.domain.model.OnvifUnsupportedException
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.domain.model.SoundSensitivity
import io.github.tiper.vigil.domain.model.PtzVelocity
import kotlin.time.Duration
import kotlinx.coroutines.flow.Flow

interface OnvifRepository {
    /** WS-Discovery needs UDP multicast, which browsers don't offer. */
    val isDiscoverySupported: Boolean

    suspend fun discover(timeout: Duration): List<DiscoveredDevice>

    suspend fun inspect(deviceServiceUrl: String, credentials: Credentials?): OnvifDevice

    /** Asks the camera to restart, which takes it offline for a while. */
    suspend fun restart(binding: OnvifBinding, credentials: Credentials?)

    suspend fun info(binding: OnvifBinding, credentials: Credentials?): CameraInfo

    /** Sets the camera's clock to ours, by hand: a camera whose clock is off isn't getting the time itself. */
    suspend fun setClock(binding: OnvifBinding, credentials: Credentials?)

    /** Turns the camera to the position it keeps as home. */
    suspend fun goHome(binding: OnvifBinding, credentials: Credentials?)

    /** Keeps where the camera is pointing as its home position. */
    suspend fun setHome(binding: OnvifBinding, credentials: Credentials?)

    /** Whether the camera's lens zooms: most that turn don't. */
    suspend fun canZoom(binding: OnvifBinding, credentials: Credentials?): Boolean

    suspend fun move(binding: OnvifBinding, credentials: Credentials?, velocity: PtzVelocity)

    /** Turns the camera a small [amount] and no further. Throws [OnvifUnsupportedException] if it can't be that exact. */
    suspend fun step(binding: OnvifBinding, credentials: Credentials?, amount: PtzVelocity)

    suspend fun stop(binding: OnvifBinding, credentials: Credentials?)

    suspend fun presets(binding: OnvifBinding, credentials: Credentials?): List<PtzPreset>

    suspend fun goToPreset(binding: OnvifBinding, credentials: Credentials?, preset: PtzPreset)

    suspend fun savePreset(binding: OnvifBinding, credentials: Credentials?, name: String)

    suspend fun deletePreset(binding: OnvifBinding, credentials: Credentials?, preset: PtzPreset)

    /**
     * One item for each detection the camera itself reports (motion, people, vehicles, line
     * crossings), while collected. Fails with [OnvifUnsupportedException] if it reports none, and
     * with other errors when the camera can't be reached. Sounds the camera measures as quieter than
     * [quietestSound] asks for aren't reported, so each viewer alerts on the sounds it cares about.
     */
    fun detections(binding: OnvifBinding, credentials: Credentials?, quietestSound: SoundSensitivity? = null): Flow<Detection>

    /** The kinds of detection the camera says it reports; none if it won't say. */
    suspend fun detectionKinds(binding: OnvifBinding, credentials: Credentials?): Set<Detection>

    /** A still picture from the camera, or `null` if it can't give one. */
    suspend fun snapshot(binding: OnvifBinding, credentials: Credentials?): ByteArray?
}
