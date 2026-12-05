package io.github.tiper.vigil.android.devicecamera

import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.Image
import android.media.ImageReader
import android.os.Build
import android.os.Handler
import android.os.SystemClock
import android.util.Log
import android.util.Range
import android.view.Surface
import io.github.tiper.vigil.domain.model.DeviceCameraSettings
import io.github.tiper.vigil.domain.model.Exposure
import io.github.tiper.vigil.domain.model.LightLevel
import io.github.tiper.vigil.domain.model.LongExposure
import io.github.tiper.vigil.domain.model.NightWatch
import io.github.tiper.vigil.domain.model.chooseFrameRateRange
import io.github.tiper.vigil.domain.model.chooseNightFrameRateRange

/**
 * Asks the camera for the pictures the light calls for, on the camera's thread: by day as it
 * chooses; by night, if [settings] say so, slower and cleaner, with exposures Vigil chooses by
 * the [meter] where there is one and the camera lets it; and with the light by the lens on while
 * [light] says so.
 *
 * @param surface the encoder's, which the pictures go to.
 * @param longExposure how long the camera can expose for, if Vigil may choose.
 */
internal class ExposureControl(
    private val settings: DeviceCameraSettings,
    characteristics: CameraCharacteristics,
    private val device: CameraDevice,
    private val session: CameraCaptureSession,
    private val surface: Surface,
    private val meter: ImageReader?,
    private val longExposure: LongExposure?,
    private val frameRate: Int,
    private val handler: Handler,
    private val light: () -> Boolean,
    private val lightLevel: () -> LightLevel,
    /** The smaller stream's encoder, while anyone is watching it; `null` when nobody is. */
    private val preview: () -> Surface? = { null },
) {
    private val noiseReduction = characteristics.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
    private val effects = characteristics.get(CameraCharacteristics.CONTROL_AVAILABLE_EFFECTS)
    private val hasLight = characteristics.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true

    private val brightestLight = characteristics.brightestLight()
    private val dayRate: Pair<Int, Int>?
    private val nightRate: Pair<Int, Int>?
    private val watch: NightWatch

    /** How the night was when this camera last stopped: a viewer changing how it streams sees it go on as it was. */
    private val before = last[device.id]?.takeIf { it.night && SystemClock.elapsedRealtime() - it.at < REMEMBERED_FOR }

    /** The most the sensor amplifies itself: past it, gain is only multiplying grain. */
    private val analog: Int

    /** How long this camera will hold a picture open while still metering the gain; see [exposurePriorityRange]. */
    private val held: LongArray? = exposurePriorityRange(characteristics)

    /** The two settings together, or none: the camera ignores one without the other. */
    private val priority = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && held != null) {
        CaptureRequest.Key(SELECT_PRIORITY, Int::class.javaObjectType) to CaptureRequest.Key(USE_PRIORITY, Long::class.javaObjectType)
    } else {
        null
    }

    init {
        val rates = characteristics.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES).orEmpty().map { it.lower to it.upper }
        dayRate = chooseFrameRateRange(rates, frameRate)
        nightRate = dayRate?.takeIf { settings.night }?.let { chooseNightFrameRateRange(rates, frameRate, it) }
        val maxIso = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.upper ?: DEFAULT_MAX_ISO
        // A camera that doesn't say: a quarter of the most it amplifies, where pictures turned grainy on the phones tried.
        analog = characteristics.get(CameraCharacteristics.SENSOR_MAX_ANALOG_SENSITIVITY)?.takeIf { it in 1..maxIso } ?: (maxIso / 4)
        watch = NightWatch(dayRate?.second ?: frameRate, analog, night = before != null)
    }

    /** Everything the camera was last asked for, or `null` before the first request. */
    private data class Asked(
        val night: Boolean,
        val lit: Boolean,
        val level: Int?,
        val exposure: Exposure?,
        val held: Long?,
        val preview: Surface?,
    )

    /** What the night was like when the camera last stopped, for when it starts again. */
    private class Remembered(val night: Boolean, val exposure: Exposure?, val held: Long?, val at: Long = SystemClock.elapsedRealtime())

    private var asked: Asked? = null

    /** What the camera chose itself, last; and what Vigil chooses at night, when it does. */
    private var chosen: Exposure? = null
    private var exposure: Exposure? = before?.exposure
    private var metered = 0L

    /** How long each picture is held open tonight, where the camera holds them; chosen as night falls. */
    private var holding: Long? = before?.held

    /**
     * What the camera did with each picture, which says when night comes. Only at night does
     * Vigil do anything with it, so by day, nothing is told for each picture.
     */
    private val seen = if (settings.night) Seen() else null

    /**
     * Starts asking, as the light and the [meter] say.
     *
     * @throws IllegalStateException or [CameraAccessException] when the camera can't be asked: nothing would say so later.
     */
    fun start() {
        meter?.setOnImageAvailableListener({ reader ->
            val brightness = reader.acquireLatestImage()?.use { it.brightness() } ?: return@setOnImageAvailableListener
            val current = exposure ?: return@setOnImageAvailableListener
            // A new exposure takes a few pictures to show: judging it sooner overdoes it.
            val now = SystemClock.elapsedRealtime()
            if (now - metered < METER_EVERY) return@setOnImageAvailableListener
            metered = now
            exposure = longExposure?.adjust(current, brightness)
            if (exposure != current) Log.d(TAG, "Brightness ${brightness.toInt()}: ${exposure?.time?.div(1_000_000)} ms at ISO ${exposure?.iso}")
            ask()
        }, handler)
        ask(starting = true)
    }

    /** Asks for the pictures again, as they now should be: the light changed, say. From any thread. */
    fun refresh() {
        handler.post(::ask)
    }

    /** @param starting whether this is the first request, whose failure is the caller's to deal with. */
    private fun ask(starting: Boolean = false) {
        // Without a slower rate to ask for, the night still has long exposures and cleaner pictures.
        val night = watch.night && settings.night
        val lit = light()
        // A share of the brightest, never below the dimmest the hardware will take, which is 1.
        val level = if (lit && brightestLight > 1) (brightestLight * lightLevel().share).toInt().coerceIn(1, brightestLight) else null
        val long = if (night && longExposure != null && meter != null) longExposure else null
        exposure = when {
            long == null -> null
            exposure == null -> chosen?.let(long::start)
            else -> exposure
        }
        val manual = exposure
        // How long each picture is held open, where the camera does that and still meters the gain:
        // as long as the light needs for the sensor's own gain, more within a frame, at most LONGEST_EXPOSURE.
        if (!night) holding = null
        val open = if (night) held?.let { range -> holding ?: heldFor(chosen).coerceIn(range[0], range[1]).also { holding = it } } else null
        last[device.id] = Remembered(night, manual, open)
        val smaller = preview()
        val want = Asked(night, lit, level, manual, open, smaller)
        if (asked == want) return
        val first = asked?.exposure == null && manual != null
        asked = want
        // The camera may have closed meanwhile, as when a viewer changes lens with the light on:
        // making the request fails then just as sending it does.
        try {
            val request = device.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
                addTarget(surface)
                // The smaller stream only costs the camera and the encoder while it's watched.
                smaller?.let(::addTarget)
                (if (night) nightRate ?: dayRate else dayRate)?.let { set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, Range(it.first, it.second)) }
                if (manual != null && meter != null) {
                    addTarget(meter.surface)
                    set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
                    set(CaptureRequest.SENSOR_EXPOSURE_TIME, manual.time)
                    set(CaptureRequest.SENSOR_SENSITIVITY, manual.iso)
                    set(CaptureRequest.SENSOR_FRAME_DURATION, maxOf(manual.time, NANOS_A_SECOND / frameRate))
                }
                if (night) {
                    // Each picture held open for longer, with the camera still choosing the gain.
                    if (open != null && priority != null) {
                        set(priority.first, EXPOSURE_PRIORITY)
                        set(priority.second, open)
                    }
                    // Dim pictures are mostly noise; the slower rate leaves time to clean them up.
                    if (noiseReduction?.contains(CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY) == true) {
                        set(CaptureRequest.NOISE_REDUCTION_MODE, CaptureRequest.NOISE_REDUCTION_MODE_HIGH_QUALITY)
                    }
                    if (settings.nightMono && effects?.contains(CaptureRequest.CONTROL_EFFECT_MODE_MONO) == true) {
                        set(CaptureRequest.CONTROL_EFFECT_MODE, CaptureRequest.CONTROL_EFFECT_MODE_MONO)
                    }
                }
                if (lit && hasLight) {
                    set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH)
                    // Dimmer than full blast, where the platform takes a strength: a torch lighting
                    // the whole room is the opposite of what a camera watching a dark one wants.
                    if (level != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                        set(CaptureRequest.FLASH_STRENGTH_LEVEL, level)
                    }
                }
            }
            if (manual == null || first) {
                val longer = when {
                    manual != null -> ", ${manual.time / 1_000_000} ms at ISO ${manual.iso} and longer"
                    open != null -> ", each held open ${open / 1_000_000} ms"
                    else -> ""
                }
                val withLight = when {
                    !lit || !hasLight -> ""
                    level != null -> " with the light at $level of $brightestLight"
                    else -> " with the light on"
                }
                Log.i(TAG, "Asking for ${if (night) "night" else "day"} pictures$longer$withLight")
            }
            session.setRepeatingRequest(request.build(), seen, handler)
        } catch (e: IllegalStateException) {
            // Not asked after all, so the next change asks again.
            asked = null
            if (starting) throw e
            // Closed meanwhile: the camera is stopping, and run() says why.
            Log.d(TAG, "The camera closed before it could be asked", e)
        } catch (e: CameraAccessException) {
            asked = null
            if (starting) throw e
            Log.d(TAG, "The camera went away before it could be asked", e)
        }
    }

    /** As long as [chosen]'s light takes at the sensor's own gain, a whole frame at least, never past [LONGEST_EXPOSURE]. */
    private fun heldFor(chosen: Exposure?): Long {
        val light = chosen?.light ?: return LONGEST_EXPOSURE
        return (light / analog).toLong().coerceIn(NANOS_A_SECOND / frameRate, LONGEST_EXPOSURE)
    }

    private inner class Seen : CameraCaptureSession.CaptureCallback() {
        private var logged = 0L

        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            val exposure = result.get(CaptureResult.SENSOR_EXPOSURE_TIME) ?: return
            val iso = result.get(CaptureResult.SENSOR_SENSITIVITY) ?: return
            val now = SystemClock.elapsedRealtime()
            if (result.get(CaptureResult.CONTROL_AE_MODE) != CaptureResult.CONTROL_AE_MODE_OFF) chosen = Exposure(exposure, iso)
            watch.see(exposure, iso, now)
            if (now - logged >= LOG_EVERY) {
                logged = now
                val frame = result.get(CaptureResult.SENSOR_FRAME_DURATION)
                Log.d(TAG, "Exposure ${exposure / 1_000_000} ms, ISO $iso, frame ${frame?.div(1_000_000)} ms, ${if (watch.night) "night" else "day"}")
            }
            ask()
        }
    }

    private companion object {
        const val TAG = "VigilCamera"

        /** For a camera that doesn't say how far it amplifies: what the phones tried go to. */
        const val DEFAULT_MAX_ISO = 3200

        /** How often, in milliseconds, the exposure at night is judged and changed. */
        const val METER_EVERY = 1_000L

        /** How often, in milliseconds, what the camera does in the light it has goes to the log. */
        const val LOG_EVERY = 30_000L

        /**
         * How long, in milliseconds, what a camera was doing still holds when it starts again: long
         * enough for a viewer changing how it streams; by the next time anyone watches, the light may have changed.
         */
        const val REMEMBERED_FOR = 60_000L

        /** By camera: what each was doing when it stopped. */
        private val last = java.util.concurrent.ConcurrentHashMap<String, Remembered>()
    }
}

/** How bright the picture is on average, from 0 for black to 255 for white: a sample of its brightness plane. */
private fun Image.brightness(): Double {
    val plane = planes[0]
    val buffer = plane.buffer
    var sum = 0L
    var count = 0
    for (y in 0 until height step 4) {
        for (x in 0 until width step 4) {
            sum += buffer.get(y * plane.rowStride + x * plane.pixelStride).toInt() and 0xFF
            count++
        }
    }
    return if (count == 0) 0.0 else sum.toDouble() / count
}
