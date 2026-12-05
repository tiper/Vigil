package io.github.tiper.vigil.android.devicecamera

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.CamcorderProfile
import android.media.ImageReader
import android.os.Build
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.util.Log
import android.util.Size
import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import io.github.tiper.vigil.domain.model.LongExposure
import io.github.tiper.vigil.domain.model.deviceCameraModes
import java.util.concurrent.ConcurrentHashMap

/**
 * What the device's cameras can do, asked once for each side: every question goes through
 * Android's camera service, and what a camera records takes a few. One that can't be asked right
 * now is asked again next time.
 */
internal class CameraCapabilities(context: Context) {
    private val manager = context.getSystemService(CameraManager::class.java)
    private val lenses = ConcurrentHashMap<DeviceCameraLens, Lens>()

    /**
     * The camera Vigil uses for one side: the one on that side, or failing that whichever the
     * device has ([id] and [characteristics] `null` if none).
     */
    class Lens(
        val id: String?,
        val characteristics: CameraCharacteristics?,
        val onThatSide: Boolean,
        val hasLight: Boolean,
        /** The brightest the light will go, or 1 for one that is only on or off. */
        val brightestLight: Int,
        val modes: List<DeviceCameraMode>,
    )

    /** Whether the device has a camera on the [lens] side. */
    fun hasLens(lens: DeviceCameraLens): Boolean = lens(lens)?.onThatSide == true

    /** Whether the camera on the [lens] side has a light by it. */
    fun hasLight(lens: DeviceCameraLens): Boolean = lens(lens)?.hasLight == true

    /** Whether the light by the [lens] can be dimmed rather than only switched on; see [brightestLight]. */
    fun dimmableLight(lens: DeviceCameraLens): Boolean = (lens(lens)?.brightestLight ?: 1) > 1

    /** The ways the camera on the [lens] side can stream; none if it can't be asked. */
    fun modes(lens: DeviceCameraLens): List<DeviceCameraMode> = lens(lens)?.modes.orEmpty()

    /** The camera for the [lens] side; `null` if the device can't be asked right now. */
    fun lens(lens: DeviceCameraLens): Lens? = lenses[lens] ?: ask(lens)?.also { lenses[lens] = it }

    private fun ask(lens: DeviceCameraLens): Lens? = try {
        val facing = if (lens == DeviceCameraLens.Front) CameraCharacteristics.LENS_FACING_FRONT else CameraCharacteristics.LENS_FACING_BACK
        val cameras = manager.cameraIdList.map { it to manager.getCameraCharacteristics(it) }
        val onThatSide = cameras.firstOrNull { (_, characteristics) -> characteristics.get(CameraCharacteristics.LENS_FACING) == facing }
        val (id, characteristics) = onThatSide ?: cameras.firstOrNull() ?: (null to null)
        Lens(
            id = id,
            characteristics = characteristics,
            onThatSide = onThatSide != null,
            hasLight = characteristics?.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
            brightestLight = characteristics?.brightestLight() ?: 1,
            modes = if (id != null && characteristics != null) modesOf(id, characteristics, avcEncoders()) else emptyList(),
        )
    } catch (_: CameraAccessException) {
        null
    }
}

/**
 * What the device's H.264 encoders can do, without making one. All of them, not just the first,
 * which is the one [MediaCodec.createEncoderByType] hands out: on the Galaxy S6 that's a software
 * encoder that stops at 1080p, though the chip's own encoder takes 4K. A size one of them takes is
 * worth offering, since a stream whose encoder refuses it steps down to the next size anyway.
 */
private fun avcEncoders(): List<MediaCodecInfo.VideoCapabilities> =
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        .filter { info -> info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) } }
        .mapNotNull { runCatching { it.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities }.getOrNull() }

/**
 * How long a picture can be held open, in nanoseconds (shortest and longest), on a camera that
 * does that itself and goes on metering the gain; `null` where it has no such setting.
 *
 * Better than Vigil choosing the whole exposure, which means turning the camera's own metering
 * off: some drivers only get tested the way their makers' camera apps use them, and the Redmi
 * 7A's leaks 21,256 bytes a picture with metering off, filling the phone's memory overnight.
 */
internal fun exposurePriorityRange(characteristics: CameraCharacteristics): LongArray? {
    // Asking a camera for a setting of its maker's own needs Android 10. Older phones go on
    // choosing the whole exposure, as they always have.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return null
    return runCatching { characteristics.get(CameraCharacteristics.Key(EXPOSURE_TIME_RANGE, LongArray::class.java)) }
        .getOrNull()
        ?.takeIf { it.size == 2 && it[1] > it[0] }
}

/** Qualcomm's settings for holding a picture open while the camera still meters the gain. */
internal const val EXPOSURE_TIME_RANGE = "org.codeaurora.qcamera3.iso_exp_priority.exposure_time_range"
internal const val SELECT_PRIORITY = "org.codeaurora.qcamera3.iso_exp_priority.select_priority"
internal const val USE_PRIORITY = "org.codeaurora.qcamera3.iso_exp_priority.use_iso_exp_priority"

/** Hold the exposure, and not the gain, to what's asked. */
internal const val EXPOSURE_PRIORITY = 1

/** Long exposures, on a camera that lets Vigil choose them. */
internal fun longExposureFor(characteristics: CameraCharacteristics): LongExposure? {
    val capabilities = characteristics.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES) ?: return null
    if (CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR !in capabilities) return null
    val times = characteristics.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE) ?: return null
    val isos = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: return null
    val longest = minOf(LONGEST_EXPOSURE, characteristics.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION) ?: LONGEST_EXPOSURE)
    // Past what the sensor amplifies itself, it's multiplying numbers: grain. A darker picture is better.
    val analog = characteristics.get(CameraCharacteristics.SENSOR_MAX_ANALOG_SENSITIVITY)?.takeIf { it >= isos.lower } ?: isos.upper
    return LongExposure(times.lower..times.upper, isos.lower..minOf(isos.upper, analog), longest)
}

/** A small copy of the picture to measure its brightness on, if the camera makes one. */
internal fun meterFor(configurations: StreamConfigurationMap?): ImageReader? {
    val size = configurations?.getOutputSizes(ImageFormat.YUV_420_888).orEmpty()
        .filter { it.width >= METER_WIDTH }
        .minByOrNull { it.width * it.height } ?: return null
    return ImageReader.newInstance(size.width, size.height, ImageFormat.YUV_420_888, 2)
}

/** Video recordings a camera may have, the biggest of which says how big it records. */
private val RECORDINGS = listOf(
    CamcorderProfile.QUALITY_HIGH,
    CamcorderProfile.QUALITY_2160P,
    CamcorderProfile.QUALITY_QHD,
    CamcorderProfile.QUALITY_2K,
    CamcorderProfile.QUALITY_4KDCI,
    CamcorderProfile.QUALITY_8KUHD,
)

/**
 * The biggest picture the camera [id] is sure to record: its biggest video recording, if it says.
 * Not just its "high quality" one, which on the Galaxy S6 is 1080p though it records 4K too.
 */
@Suppress("DEPRECATION") // Its replacement needs Android 12.
private fun recordingSize(id: String): Pair<Int, Int>? {
    val number = id.toIntOrNull() ?: return null
    return RECORDINGS.mapNotNull { quality ->
        runCatching {
            if (CamcorderProfile.hasProfile(number, quality)) CamcorderProfile.get(number, quality) else null
        }.getOrNull()?.let { it.videoFrameWidth to it.videoFrameHeight }
    }.maxByOrNull { (width, height) -> width * height }
}

/**
 * The ways the camera [id] can stream through any of the [encoders]: sizes up to its biggest
 * recording, as bigger isn't promised and some cameras crash on it (the Galaxy S6's front one
 * takes the camera service down with it), at rates the camera and an encoder both keep up.
 */
private fun modesOf(id: String, characteristics: CameraCharacteristics, encoders: List<MediaCodecInfo.VideoCapabilities>): List<DeviceCameraMode> {
    val configurations = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP) ?: return emptyList()
    val fastest = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)?.maxOfOrNull { it.upper } ?: Int.MAX_VALUE
    val recording = recordingSize(id)
    val sizes = configurations.getOutputSizes(MediaCodec::class.java).orEmpty()
        .filter { recording == null || (it.width <= recording.first && it.height <= recording.second) }
    val modes = deviceCameraModes(sizes.map { it.width to it.height }) { width, height, rate ->
        val least = configurations.getOutputMinFrameDuration(MediaCodec::class.java, Size(width, height))
        val encodable = encoders.isEmpty() || encoders.any { runCatching { it.areSizeAndRateSupported(width, height, rate.toDouble()) }.getOrDefault(false) }
        rate <= fastest && least * rate <= NANOS_A_SECOND && encodable
    }
    // Which sizes a device offers is the first thing to know when one is missing.
    Log.i(TAG, "Camera $id records up to ${recording?.let { "${it.first}x${it.second}" } ?: "what it likes"}, at most $fastest a second; offering $modes")
    return modes
}

private const val TAG = "VigilCameraCapabilities"

internal const val NANOS_A_SECOND = 1_000_000_000L

/** The longest a picture is exposed for at night, in nanoseconds: ten a second, still smooth enough to watch. */
internal const val LONGEST_EXPOSURE = 100_000_000L

/** The width, about, of the copy of the picture its brightness is measured on. */
private const val METER_WIDTH = 160

/**
 * The brightest the light by this lens goes, as the hardware counts it; 1 for one that is only on
 * or off.
 *
 * Two things have to hold for anything else. The hardware has to report more than one strength,
 * and the platform has to let a strength be asked for *while the camera is open*, which only
 * `FLASH_STRENGTH_LEVEL` does, from Android 15. Android 13's `turnOnTorchWithStrengthLevel` is no
 * use here: it refuses while a capture session holds the camera. So below Android 15 the answer is
 * 1 whatever the hardware says, and everything else can read this one value without a version check.
 */
internal fun CameraCharacteristics.brightestLight(): Int =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
        get(CameraCharacteristics.FLASH_INFO_STRENGTH_MAXIMUM_LEVEL)?.takeIf { it > 0 } ?: 1
    } else {
        1
    }
