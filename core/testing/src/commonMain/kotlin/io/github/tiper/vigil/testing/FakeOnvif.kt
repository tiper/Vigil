package io.github.tiper.vigil.testing

import io.github.tiper.vigil.domain.model.CameraInfo
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.domain.model.LumaFrame
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.OnvifDevice
import io.github.tiper.vigil.domain.model.OnvifUnsupportedException
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.domain.model.RtspProbeResult
import io.github.tiper.vigil.domain.model.SoundSensitivity
import io.github.tiper.vigil.domain.model.WebPtz
import io.github.tiper.vigil.domain.repository.OnvifRepository
import io.github.tiper.vigil.domain.repository.RtspProbeRepository
import io.github.tiper.vigil.domain.repository.WebPtzRepository
import io.github.tiper.vigil.domain.service.KeyframeDecoder
import io.github.tiper.vigil.domain.service.PcmOnly
import io.github.tiper.vigil.domain.service.SoundDecoder
import io.github.tiper.vigil.video.VideoFrame
import kotlin.time.Duration
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * An ONVIF camera at every address, which answers with [device] (none while it's `null`) and says
 * [info] about itself. Restarting and setting the clock are counted, and fail while [failing].
 * Setting the clock puts [info]'s clock right unless [clockStaysWrong], as some cameras do.
 */
class FakeOnvif(var device: OnvifDevice? = null) : OnvifRepository {
    var info: CameraInfo? = null
    var failing = false
    var clockStaysWrong = false
    var restarts = 0
    var clockSets = 0
    var zooms = false

    /** Whether it can turn a small amount and no further. */
    var steps = true

    /** What it was told to do with its motors, in order. */
    val turns = mutableListOf<Turn>()

    /** The positions saved on the camera at an address, for whoever signs in. */
    var saved: suspend (OnvifBinding, Credentials?) -> List<PtzPreset> = { _, _ -> emptyList() }

    /** @param velocity which way, or `null` to stop. */
    data class Turn(val binding: OnvifBinding, val credentials: Credentials?, val velocity: PtzVelocity?)

    /** Every address asked what device it is. */
    val inspected = mutableListOf<String>()

    override val isDiscoverySupported = false
    override suspend fun discover(timeout: Duration): List<DiscoveredDevice> = emptyList()
    override suspend fun inspect(deviceServiceUrl: String, credentials: Credentials?): OnvifDevice {
        inspected += deviceServiceUrl
        return device ?: error("No answer")
    }

    override suspend fun restart(binding: OnvifBinding, credentials: Credentials?) {
        if (failing) error("No answer")
        restarts++
    }

    override suspend fun info(binding: OnvifBinding, credentials: Credentials?): CameraInfo = info ?: error("No answer")

    override suspend fun setClock(binding: OnvifBinding, credentials: Credentials?) {
        if (failing) error("No answer")
        clockSets++
        if (!clockStaysWrong) info = info?.copy(clockOffset = Duration.ZERO)
    }

    override suspend fun goHome(binding: OnvifBinding, credentials: Credentials?) = error("Not used")
    override suspend fun setHome(binding: OnvifBinding, credentials: Credentials?) = error("Not used")
    override suspend fun move(binding: OnvifBinding, credentials: Credentials?, velocity: PtzVelocity) {
        turns += Turn(binding, credentials, velocity)
    }

    override suspend fun canZoom(binding: OnvifBinding, credentials: Credentials?): Boolean = if (failing) error("No answer") else zooms
    override suspend fun step(binding: OnvifBinding, credentials: Credentials?, amount: PtzVelocity) {
        if (!steps) throw OnvifUnsupportedException()
        turns += Turn(binding, credentials, amount)
    }

    override suspend fun stop(binding: OnvifBinding, credentials: Credentials?) {
        turns += Turn(binding, credentials, velocity = null)
    }

    override suspend fun presets(binding: OnvifBinding, credentials: Credentials?): List<PtzPreset> = saved(binding, credentials)
    override suspend fun goToPreset(binding: OnvifBinding, credentials: Credentials?, preset: PtzPreset) = error("Not used")
    override suspend fun savePreset(binding: OnvifBinding, credentials: Credentials?, name: String) = Unit
    override suspend fun deletePreset(binding: OnvifBinding, credentials: Credentials?, preset: PtzPreset) = error("Not used")
    override fun detections(binding: OnvifBinding, credentials: Credentials?, quietestSound: SoundSensitivity?): Flow<Detection> = emptyFlow()
    override suspend fun detectionKinds(binding: OnvifBinding, credentials: Credentials?): Set<Detection> = emptySet()
    override suspend fun snapshot(binding: OnvifBinding, credentials: Credentials?): ByteArray? = null
}

/** No RTSP to probe: finding a stream goes by ONVIF alone. */
class FakeRtspProbe : RtspProbeRepository {
    override val isSupported = false
    override val isPlayable = true
    override suspend fun probe(url: String, credentials: Credentials?): RtspProbeResult = RtspProbeResult.NotFound
}

/** Web controls that answer with [found] once a search [takes] its time, or that fail to answer while [failing]. */
class FakeWebPtz(var found: WebPtz? = null, var failing: Boolean = false, var takes: Duration = Duration.ZERO) : WebPtzRepository {
    /** Every host searched. */
    val searched = mutableListOf<String>()

    override suspend fun move(ptz: WebPtz, credentials: Credentials?, velocity: PtzVelocity) = error("Not used")
    override suspend fun stop(ptz: WebPtz, credentials: Credentials?) = error("Not used")
    override suspend fun presets(ptz: WebPtz, credentials: Credentials?): List<PtzPreset> = error("Not used")
    override suspend fun goToPreset(ptz: WebPtz, credentials: Credentials?, preset: PtzPreset) = error("Not used")
    override suspend fun find(host: String, port: Int?, secure: Boolean, credentials: Credentials?): WebPtz? {
        searched += host
        delay(takes)
        return if (failing) error("No network") else found
    }
}

/** A decoder that's there or not, and turns nothing into pictures. */
class FakeKeyframes(override val isAvailable: Boolean) : KeyframeDecoder {
    override suspend fun jpeg(keyframe: VideoFrame): ByteArray? = null
    override suspend fun luma(keyframe: VideoFrame): LumaFrame? = null
}

/** A sound decoder that's there or not, and hears PCM only. */
class FakeSound(override val isAvailable: Boolean) : SoundDecoder {
    override fun open(): SoundDecoder.Decoding = PcmOnly
}
