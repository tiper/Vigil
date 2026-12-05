package io.github.tiper.vigil.android.devicecamera

import android.util.Log
import io.github.tiper.vigil.domain.service.KeyframeDecoder
import io.github.tiper.vigil.video.VideoFrame
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Single pictures of what the camera sees, as a JPEG: what recorders ask for when they poll a
 * snapshot address instead of opening the stream. Nearly everything that can show a camera at all
 * can show one of these, which is why it's worth offering.
 *
 * Asking wakes the camera, as a viewer would, and lets it rest again afterwards — a recorder that
 * polls every few seconds keeps it awake rather than starting it over and over. Pictures are kept
 * for [KEPT] so that several recorders polling at once cost one encode between them.
 *
 * The camera writes the JPEG itself where it will, which costs no video decoder. Only where it
 * won't is one of the streamed pictures decoded back instead, and an old phone encoding a big
 * stream often has no decoder to spare for that.
 *
 * @param cameraUp whether the camera is running: a still waits for it rather than giving up early.
 * @param fromCamera asks the camera for a JPEG directly; `null` where it won't draw one.
 * @param keyframes turns one encoded picture into a JPEG; unavailable on platforms that can't.
 * @param latest the newest picture a viewer could start from, `null` before the first.
 * @param keepKeyframes asks the server to start keeping that picture, which it doesn't by default.
 * @param wanted raised while a still is being waited for, which is what keeps the camera running.
 * @param askForOne asks the encoder for a picture now, rather than waiting for the next one due.
 */
internal class DeviceCameraStills(
    private val cameraUp: () -> Boolean,
    private val fromCamera: suspend () -> ByteArray?,
    private val keyframes: KeyframeDecoder,
    private val latest: StateFlow<VideoFrame?>,
    private val keepKeyframes: (Boolean) -> Unit,
    private val wanted: MutableStateFlow<Int>,
    private val askForOne: () -> Unit,
) {
    private val lock = Mutex()
    private var kept: Pair<TimeMark, ByteArray>? = null

    /**
     * Whether this device can make one at all. The camera's own JPEGs aren't known about until it
     * is running, so this rules out only a platform that can do neither.
     */
    val isAvailable: Boolean get() = true

    /** The newest picture, or `null` if the camera didn't manage one. */
    suspend fun jpeg(): ByteArray? =
        // One at a time: two recorders asking together shouldn't both wake the camera and encode.
        lock.withLock {
            kept?.takeIf { (at, _) -> at.elapsedNow() < KEPT }?.second ?: make()
        }

    private suspend fun make(): ByteArray? {
        // Waking the camera is the first thing either way needs.
        wanted.update { it + 1 }
        try {
            // It may be waking up, and its own JPEG is worth the wait; once it is there, a camera
            // that simply won't draw one says so at once, and the stream is decoded instead.
            withTimeoutOrNull(WAIT) {
                while (!cameraUp()) delay(LOOK_AGAIN)
            }
            // What the camera draws itself, where it will: no video decoder is involved.
            fromCamera()?.let { jpeg ->
                kept = TimeSource.Monotonic.markNow() to jpeg
                return jpeg
            }
        } finally {
            wanted.update { it - 1 }
        }
        return fromTheStream()
    }

    /** The fallback, for a camera that won't draw a still: decode one it already sent. */
    private suspend fun fromTheStream(): ByteArray? {
        if (!keyframes.isAvailable) return null
        // Nothing is kept until the first ask, so the first still waits for the next keyframe.
        keepKeyframes(true)
        val before = latest.value
        wanted.update { it + 1 }
        val frame = try {
            askForOne()
            // Each keyframe replaces the last, so a picture that isn't the one we started with is new.
            withTimeoutOrNull(WAIT) { latest.first { it != null && it !== before } }
                ?: latest.value // The camera sent nothing new; an old picture beats no picture.
        } finally {
            wanted.update { it - 1 }
        }
        if (frame == null) {
            // Serialised by the lock and capped by KEPT, so this can't run away with the log.
            Log.w(TAG, "The camera sent no picture to make a still from")
            return null
        }
        val jpeg = keyframes.jpeg(frame)
        if (jpeg == null) {
            // A weak phone can be out of codecs: encoding the stream leaves nothing to decode a
            // picture with, and the platform refuses the decoder with "out of resources". Nothing
            // to be done here, but it should be findable in the log rather than a bare 503.
            Log.w(TAG, "Couldn't decode a still; on an older phone the encoder may be using the only codec")
            return null
        }
        kept = TimeSource.Monotonic.markNow() to jpeg
        return jpeg
    }

    private companion object {
        /** How long a picture is handed out again before another is made. */
        val KEPT: Duration = 1.seconds

        /** How long to wait for the camera to send a picture, which includes it waking up. */
        val WAIT: Duration = 6.seconds

        /** How often the camera is looked for while it wakes. */
        val LOOK_AGAIN: Duration = 50.milliseconds
        const val TAG = "VigilCamera"
    }
}
