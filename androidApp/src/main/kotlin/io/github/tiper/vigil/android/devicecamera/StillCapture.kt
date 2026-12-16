package io.github.tiper.vigil.android.devicecamera

import android.graphics.ImageFormat
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.ImageReader
import android.os.Handler
import android.util.Log
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Takes a single JPEG straight from the camera, the way a phone's own camera app does.
 *
 * The alternative is to decode one of the pictures already being streamed, which needs a video
 * decoder — and an old phone encoding a 1080p stream often has none to spare, so that fails with
 * "out of resources" on exactly the hardware this is meant to serve. The camera can write a JPEG
 * without any of that, because the chip that makes the picture does it on the way out.
 *
 * The cost is one more thing for the camera to draw on, which some cameras refuse; the session is
 * built so that losing this is the first thing given up, and stills simply aren't offered then.
 */
internal class StillCapture(
    private val camera: CameraDevice,
    private val session: CameraCaptureSession,
    private val reader: ImageReader,
    private val handler: Handler,
) {
    /** One at a time: the reader holds a single picture, and two takers would race for it. */
    private val lock = Mutex()

    /** A JPEG of what the camera sees now, or `null` if it didn't manage one. */
    suspend fun take(): ByteArray? = lock.withLock {
        withTimeoutOrNull(TIMEOUT) { capture() }
    }

    private suspend fun capture(): ByteArray? {
        val taken = CompletableDeferred<ByteArray?>()
        // One that came too late for whoever asked would be taken for this one.
        runCatching { reader.acquireLatestImage()?.close() }
        reader.setOnImageAvailableListener({ ready ->
            val bytes = runCatching {
                ready.acquireLatestImage()?.use { image ->
                    val buffer = image.planes[0].buffer
                    ByteArray(buffer.remaining()).also(buffer::get)
                }
            }.getOrNull()
            taken.complete(bytes)
        }, handler)
        try {
            val request = camera.createCaptureRequest(TEMPLATE).apply {
                addTarget(reader.surface)
                // Taken as the stream is being taken, so it looks like the stream: the exposure and
                // white balance the camera has settled on, not a fresh guess for a photograph.
                set(CaptureRequest.CONTROL_CAPTURE_INTENT, CaptureRequest.CONTROL_CAPTURE_INTENT_VIDEO_SNAPSHOT)
                set(CaptureRequest.JPEG_QUALITY, QUALITY)
            }.build()
            val failed = suspendCancellableCoroutine { continuation ->
                session.capture(
                    request,
                    object : CameraCaptureSession.CaptureCallback() {
                        override fun onCaptureFailed(session: CameraCaptureSession, request: CaptureRequest, failure: CaptureFailure) {
                            if (continuation.isActive) continuation.resume(true)
                        }

                        override fun onCaptureCompleted(
                            session: CameraCaptureSession,
                            request: CaptureRequest,
                            result: android.hardware.camera2.TotalCaptureResult,
                        ) {
                            if (continuation.isActive) continuation.resume(false)
                        }
                    },
                    handler,
                )
            }
            if (failed) {
                Log.w(TAG, "The camera wouldn't take a still")
                return null
            }
            return taken.await()
        } catch (e: CancellationException) {
            throw e // An IllegalStateException too.
        } catch (e: IllegalStateException) {
            // The camera closed while this was being asked for; the caller gets no picture.
            Log.d(TAG, "The camera went away before it could take a still", e)
            return null
        } finally {
            reader.setOnImageAvailableListener(null, handler)
        }
    }

    internal companion object {
        private const val TAG = "VigilCamera"

        /** Asking as a video snapshot keeps the stream running; a photo request would interrupt it. */
        private const val TEMPLATE = CameraDevice.TEMPLATE_VIDEO_SNAPSHOT
        private const val QUALITY: Byte = 85
        private const val TIMEOUT = 5_000L

        /**
         * A reader for stills the size of what is being streamed, so a recorder's picture matches
         * the video, or the nearest size the camera offers below it. `null` where it offers none.
         */
        fun readerFor(configurations: StreamConfigurationMap?, mode: DeviceCameraMode): ImageReader? {
            val sizes = configurations?.getOutputSizes(ImageFormat.JPEG).orEmpty()
            if (sizes.isEmpty()) return null
            val wanted = mode.width.toLong() * mode.height
            val size = sizes.filter { it.width.toLong() * it.height <= wanted }.maxByOrNull { it.width.toLong() * it.height }
                ?: sizes.minByOrNull { it.width.toLong() * it.height }
                ?: return null
            // One picture at a time: nothing here wants a backlog, and each is megabytes.
            return ImageReader.newInstance(size.width, size.height, ImageFormat.JPEG, 1)
        }
    }
}
