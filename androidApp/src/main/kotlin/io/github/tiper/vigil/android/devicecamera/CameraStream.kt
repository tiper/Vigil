package io.github.tiper.vigil.android.devicecamera

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.media.ImageReader
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import io.github.tiper.vigil.domain.model.DEVICE_CAMERA_PREVIEW_MODE
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import io.github.tiper.vigil.domain.model.LightLevel
import io.github.tiper.vigil.domain.model.DeviceCameraSettings
import io.github.tiper.vigil.domain.model.chooseMode
import io.github.tiper.vigil.domain.model.deviceCameraBitRate
import io.github.tiper.vigil.domain.model.modesForStandIn
import io.github.tiper.vigil.rtsp.server.RtspServer
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** The camera can't be used right now: there's none, something else has it, or it broke off. */
internal class CameraUnavailableException(
    message: String,
    cause: Throwable? = null,
    /** Android keeps the camera from Vigil while it hasn't been opened since it started in the background. */
    val needsOpening: Boolean = false,
) : Exception(message, cause)

/** A surface the camera was given had gone before it could draw on it. */
internal class SurfaceLostException(cause: IllegalArgumentException) : Exception("A surface went away before the camera drew on it", cause)

/**
 * Runs [start], and once more if it lost a surface. With every hardware codec in use, an encoder's
 * start makes Android take one from another app and make the encoder again under the same object,
 * which abandons the surface it had already given out. By then the other app's codec is Vigil's,
 * so a second start, with new encoders and surfaces, should get the hardware.
 *
 * @param onLost told of the first loss; a parameter since the unit tests' Android can't log.
 */
internal suspend fun <T> againIfSurfaceLost(onLost: (SurfaceLostException) -> Unit = {}, start: suspend () -> T): T {
    try {
        return start()
    } catch (e: SurfaceLostException) {
        onLost(e)
    }
    try {
        return start()
    } catch (e: SurfaceLostException) {
        throw CameraUnavailableException("The camera's surfaces went away", e)
    }
}

/**
 * The device's camera, encoded as H.264 by its own encoder and handed to [server]. The camera
 * draws straight onto the encoder's surface, so no picture passes through the app, except for a
 * software encoder, whose pictures the GPU draws again. One stands in, at 480p at most or the
 * nearest the camera has, when the chip's can't be had or won't start, until the camera next starts.
 *
 * @param lens the camera to use and what it can do, as [CameraCapabilities] knows it, so that
 * waking doesn't ask Android's camera service again; `null` while it can't be asked.
 */
internal class CameraStream(
    private val context: Context,
    private val settings: DeviceCameraSettings,
    private val server: RtspServer,
    private val lens: () -> CameraCapabilities.Lens?,
    /** How it streams, once known: the nearest the lens and its encoder manage to what was asked. */
    private val onStreaming: (DeviceCameraMode) -> Unit,
    /** Where the stream for grids goes: the smaller one, or the whole one where the camera or its encoders only manage that. */
    private val preview: RtspServer? = null,
    /** Whether anyone is watching the stream for grids: a smaller one costs nothing while nobody is. */
    private val previewWanted: () -> Boolean = { false },
) {
    @Volatile
    private var encoder: MediaCodec? = null

    /** Whether the light is on, as a viewer asked. It stays so through the camera resting and coming back. */
    @Volatile
    private var light = false

    /** How bright that light is, as a viewer asked; ignored by a lens that can't be dimmed. */
    @Volatile
    private var lightLevel = LightLevel.Faint

    /** What asks the running camera for its pictures. */
    @Volatile
    private var exposure: ExposureControl? = null

    /** Takes single JPEGs, where the camera would draw them; `null` where it won't. */
    @Volatile
    private var stills: StillCapture? = null

    /**
     * Whether the camera will draw single JPEGs: `null` until it has started and the question is
     * settled, so that a still asked for while it wakes waits rather than being refused.
     */
    private val drawsStills = MutableStateFlow<Boolean?>(null)

    /** The smaller stream's encoder, while there is one. */
    @Volatile
    private var previewEncoder: MediaCodec? = null

    /** Someone started or stopped watching the smaller stream: the camera is asked again, with it or without. */
    fun previewChanged() {
        exposure?.refresh()
    }

    /** Turns the light by the lens on or off, on a device that has one. */
    fun light(on: Boolean) {
        light = on
        exposure?.refresh()
    }

    /** Sets how bright that light shines, where the platform and the lens allow it. */
    fun lightLevel(level: LightLevel) {
        lightLevel = level
        exposure?.refresh()
    }

    /**
     * A JPEG of what the camera sees now, taken by the camera itself rather than decoded back out
     * of the stream; `null` while the camera is resting or won't draw stills.
     */
    suspend fun still(): ByteArray? {
        // Starting takes a moment, and until it has, nothing here knows whether this camera draws
        // stills at all. Waiting for that beats refusing a recorder that asked a second too early.
        // Not for ever: one that's replaced before it starts never knows.
        if (withTimeoutOrNull(STILLS_KNOWN) { drawsStills.first { it != null } } != true) return null
        return stills?.take()
    }

    /** Makes the next picture one a new viewer can start from. */
    fun requestKeyframe() {
        encoder?.requestKeyframe()
    }

    /** The same for grids, from whichever encoder makes their pictures. */
    fun requestPreviewKeyframe() {
        (previewEncoder ?: encoder)?.requestKeyframe()
    }

    /**
     * Streams until cancelled, starting once more if a surface went away as it started, as the
     * Mi 11's 4K encoder's did while another app was playing video.
     *
     * @throws CameraUnavailableException when the camera can't be used, at the start or later.
     */
    suspend fun run(): Nothing = againIfSurfaceLost(
        onLost = { Log.i(TAG, "A surface went away before the camera drew on it: starting again", it) },
    ) { stream() }

    private suspend fun stream(): Nothing {
        val thread = HandlerThread("vigil-camera").apply { start() }
        val handler = Handler(thread.looper)
        val broken = CompletableDeferred<Nothing>()
        var codec: MediaCodec? = null
        var input: EncoderInput? = null
        var camera: CameraDevice? = null
        var meter: ImageReader? = null
        var stillReader: ImageReader? = null
        var smaller: EncoderInput? = null
        val outlet = StreamOutlet(server)
        try {
            val manager = context.getSystemService(CameraManager::class.java)
            val found = lens() ?: throw CameraUnavailableException("The cameras can't be asked about")
            val id = found.id ?: throw CameraUnavailableException("No camera")
            val characteristics = found.characteristics ?: throw CameraUnavailableException("No camera")
            var opened = openAvcEncoder(encodersToTry())
            codec = opened.codec
            val configurations = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            // Where the camera will hold a picture open for as long as Vigil asks and still meter
            // the gain itself, that's the better way to the same long exposures: a camera left
            // metering keeps working as its makers tested it. Choosing the exposure ourselves
            // means turning its metering off, which some cameras take badly: the Redmi 7A's driver
            // leaks 21,256 bytes a picture that way, and fills the phone's memory overnight.
            val held = exposurePriorityRange(characteristics)
            val longExposure = if (settings.night && held == null) longExposureFor(characteristics) else null

            camera = manager.open(id, handler, broken)
            // A small copy of the picture says how bright it is, to choose long exposures by.
            meter = longExposure?.let { meterFor(configurations) }

            // Encoders and cameras say they take sizes their hardware then refuses: the Galaxy S6's
            // encoder takes 4K when the camera starts, but not always when switching to it, and its
            // front camera won't record its biggest picture at all. The next smaller size it is.
            fun modes() = if (opened.encoder.standsIn) modesForStandIn(found.modes) else found.modes
            var untried = modes()
            var streaming: Pair<DeviceCameraMode, CameraCaptureSession>? = null
            while (streaming == null) {
                val mode = chooseMode(untried, settings.mode)
                if (mode == null) {
                    if (opened.others.isEmpty()) throw CameraUnavailableException("No picture size the camera and encoder both take")
                    // Other apps may have left the chip's encoder too little to run on, at any size.
                    opened.codec.release()
                    opened = openAvcEncoder(opened.others)
                    codec = opened.codec
                    untried = modes()
                    continue
                }
                val (width, height, frameRate) = mode
                untried = untried.filter { it.pixels < mode.pixels }
                try {
                    input = opened.start(outlet, mode, broken, handler)
                } catch (e: RuntimeException) { // MediaCodec.CodecException, or a size it won't take.
                    Log.w(TAG, "The encoder won't take ${width}x$height", e)
                    // One that's gone for good takes no smaller size either.
                    if (runCatching { opened.codec.reset() }.isFailure) untried = emptyList()
                    continue
                }
                val drawn = input.surface
                // The camera draws the grid's small pictures itself, on a second encoder, rather
                // than anything shrinking the big ones afterwards. It is only fed while watched.
                if (smaller == null) smaller = preview?.let { small ->
                    chooseMode(found.modes, DEVICE_CAMERA_PREVIEW_MODE)?.let { mode ->
                        startPreview(small, mode, broken, handler)?.also { previewEncoder = it.codec }
                    }
                }
                runCatching { stillReader?.close() }
                stillReader = StillCapture.readerFor(configurations, mode)
                // Stills are the first thing given up: a camera that won't draw them still streams.
                val session = camera.session(listOfNotNull(drawn, smaller?.surface, meter?.surface, stillReader?.surface), handler)
                    ?: camera.session(listOfNotNull(drawn, smaller?.surface, meter?.surface), handler)?.also {
                        if (stillReader != null) Log.i(TAG, "The camera won't draw stills as well: snapshots come from the stream instead")
                        stillReader?.close()
                        stillReader = null
                    }
                    ?: camera.session(listOfNotNull(drawn, smaller?.surface), handler)?.also {
                        if (meter != null) Log.i(TAG, "The camera won't measure the picture: no long exposures")
                        meter?.close()
                        meter = null
                        stillReader?.close()
                        stillReader = null
                    }
                    ?: camera.session(listOf(drawn), handler)?.also {
                        if (smaller != null) Log.i(TAG, "The camera won't draw the smaller stream as well: grids get the whole one")
                        stillReader?.close()
                        stillReader = null
                        smaller?.let {
                            it.release()
                            // Stopped first: otherwise its last output could reach grids after the whole stream's.
                            runCatching { it.codec.stop() }
                            runCatching { it.codec.release() }
                        }
                        smaller = null
                        previewEncoder = null
                    }
                if (session == null) {
                    Log.w(TAG, "The camera won't record ${width}x$height")
                    input.release()
                    input = null
                    opened.codec.reset()
                    continue
                }
                Log.i(TAG, "Streaming ${width}x$height at $frameRate a second, ${deviceCameraBitRate(width, height, frameRate) / 1000} kbit/s")
                streaming = mode to session
            }
            val (mode, session) = streaming
            encoder = codec
            if (smaller == null) preview?.let(outlet::serveToo)
            val control = ExposureControl(
                settings, characteristics, camera, session, input!!.surface, meter, longExposure, mode.frameRate, handler,
                light = { light },
                lightLevel = { lightLevel },
                preview = { smaller?.surface?.takeIf { previewWanted() } },
            )
            exposure = control
            stills = stillReader?.let { StillCapture(camera, session, it, handler) }
            drawsStills.value = stills != null
            control.start()
            onStreaming(mode)
            broken.await()
        } catch (e: CancellationException) { // Which is an IllegalStateException too.
            throw e
        } catch (e: CameraAccessException) {
            throw CameraUnavailableException("The camera can't be used", e, needsOpening = e.reason == CameraAccessException.CAMERA_DISABLED)
        } catch (e: IllegalStateException) { // The camera or the encoder, closed under us.
            throw CameraUnavailableException("The camera stopped", e)
        } catch (e: IllegalArgumentException) {
            throw CameraUnavailableException("The camera or the encoder refused the settings", e)
        } catch (e: SecurityException) {
            throw CameraUnavailableException("No permission to use the camera", e)
        } catch (e: IOException) {
            throw CameraUnavailableException("No H.264 encoder", e)
        } finally {
            encoder = null
            previewEncoder = null
            exposure = null
            runCatching { camera?.close() }
            smaller?.let {
                runCatching { it.release() }
                runCatching { it.codec.stop() }
                runCatching { it.codec.release() }
            }
            stills = null
            drawsStills.value = null
            runCatching { stillReader?.close() }
            stillReader = null
            runCatching { meter?.close() }
            meter = null
            runCatching { input?.release() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            thread.quitSafely()
        }
    }

    /**
     * A started encoder for the smaller stream, or `null` where the device won't make a second one:
     * the big stream matters more than the grid's.
     */
    private fun startPreview(server: RtspServer, mode: DeviceCameraMode, broken: CompletableDeferred<Nothing>, handler: Handler): EncoderInput? {
        var encoders = encodersToTry()
        while (true) {
            val opened = try {
                openAvcEncoder(encoders)
            } catch (e: IOException) {
                Log.i(TAG, "No second encoder for the smaller stream: grids get the whole one", e)
                return null
            }
            try {
                val input = opened.start(StreamOutlet(server), mode, broken, handler)
                Log.i(TAG, "Grids are served ${mode.width}x${mode.height} at ${mode.frameRate} a second")
                return input
            } catch (e: RuntimeException) { // MediaCodec.CodecException, or a size it won't take.
                Log.i(TAG, "${opened.encoder.name} won't start for the smaller stream", e)
                opened.codec.release()
                encoders = opened.others
            }
        }
    }

    /** Starts the encoder on pictures as [mode] has them, and gives what the camera draws them on. */
    private fun OpenedEncoder<MediaCodec>.start(outlet: StreamOutlet, mode: DeviceCameraMode, broken: CompletableDeferred<Nothing>, handler: Handler): EncoderInput {
        codec.setCallback(EncoderOutput(outlet, broken), handler)
        codec.configure(format(mode, paced = encoder.software), null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        val input = EncoderInput(codec, redraws = encoder.software, mode, broken::fail)
        try {
            codec.start()
        } catch (e: RuntimeException) {
            input.release()
            throw e
        }
        return input
    }

    /** @param paced whether the pictures come at the mode's rate already, as [PictureRedrawer]'s do: choosing among them twice loses too many. */
    private fun format(mode: DeviceCameraMode, paced: Boolean) = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, mode.width, mode.height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
        setInteger(MediaFormat.KEY_BIT_RATE, deviceCameraBitRate(mode.width, mode.height, mode.frameRate))
        setInteger(MediaFormat.KEY_FRAME_RATE, mode.frameRate)
        // How long a viewer that fell behind waits to see again.
        setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, KEYFRAME_SECONDS)
        // A camera that can't go as slow as asked: the encoder skips the extra pictures.
        if (!paced && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, mode.frameRate.toFloat())
    }

    private companion object {
        const val TAG = "VigilCamera"

        /** How long a camera may take to start before a still is given up on, in milliseconds. */
        const val STILLS_KNOWN = 6_000L
    }
}

/**
 * Seconds from one keyframe to the next: how long a viewer that fell behind waits to see again.
 * Twice that where the encoder has to be asked; see [Keyframes].
 */
internal const val KEYFRAME_SECONDS = 2

/** Pictures stopped reaching the encoder: the camera starts over. */
private fun CompletableDeferred<Nothing>.fail(e: Exception) {
    completeExceptionally(CameraUnavailableException("Pictures can't be drawn for the encoder", e))
}

/** Opens the camera. Whatever goes wrong with it after that completes [broken]. */
@SuppressLint("MissingPermission") // The service doesn't start without it.
private suspend fun CameraManager.open(id: String, handler: Handler, broken: CompletableDeferred<Nothing>): CameraDevice =
    suspendCancellableCoroutine { continuation ->
        fun fail(camera: CameraDevice, message: String, needsOpening: Boolean = false) {
            camera.close()
            val error = CameraUnavailableException(message, needsOpening = needsOpening)
            if (continuation.isActive) continuation.resumeWithException(error) else broken.completeExceptionally(error)
        }
        openCamera(
            id,
            object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) {
                    if (continuation.isActive) continuation.resume(camera) else camera.close()
                }

                // Another app took the camera, or the user turned cameras off for every app.
                override fun onDisconnected(camera: CameraDevice) = fail(camera, "The camera was taken away")

                // Disabled is also what Android says to an app that started in the background.
                override fun onError(camera: CameraDevice, error: Int) =
                    fail(camera, "The camera failed ($error)", needsOpening = error == CameraDevice.StateCallback.ERROR_CAMERA_DISABLED)
            },
            handler,
        )
    }

/**
 * The session [create] answers with, or `null` where the camera turned its surfaces down.
 *
 * Most cameras only answer that they can't draw on a set of surfaces. Some fail as well: once the
 * Mi 11's has turned down the grid's surface beside a 4K one, every later set with that surface
 * fails with [CameraAccessException.CAMERA_ERROR]. A smaller set may still do, so that isn't the
 * end of the camera; any other reason, such as the camera being disabled, is. A surface that had
 * gone already is a [SurfaceLostException] rather than a set turned down: the encoder behind it
 * has to be made again, which only a new start does. The failure is caught out here because
 * Android may answer as well, and resuming twice would throw.
 */
internal suspend fun <S : Any> awaitSession(
    reasonOf: (CameraAccessException) -> Int = CameraAccessException::getReason,
    create: (answer: (S?) -> Unit) -> Unit,
): S? =
    try {
        suspendCancellableCoroutine { continuation ->
            create { if (continuation.isActive) continuation.resume(it) }
        }
    } catch (e: CameraAccessException) {
        if (reasonOf(e) == CameraAccessException.CAMERA_ERROR) null else throw e
    } catch (e: IllegalArgumentException) {
        throw SurfaceLostException(e)
    }

/** A session drawing on [surfaces], or null if the camera can't draw on them all at once. */
private suspend fun CameraDevice.session(surfaces: List<Surface>, handler: Handler): CameraCaptureSession? =
    awaitSession { answer ->
        val callback = object : CameraCaptureSession.StateCallback() {
            override fun onConfigured(session: CameraCaptureSession) = answer(session)

            override fun onConfigureFailed(session: CameraCaptureSession) = answer(null)
        }
        @Suppress("DEPRECATION") // Its replacement needs Android 9.
        createCaptureSession(surfaces, callback, handler)
    }
