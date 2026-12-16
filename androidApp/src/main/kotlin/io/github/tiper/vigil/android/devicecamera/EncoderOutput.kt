package io.github.tiper.vigil.android.devicecamera

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Bundle
import io.github.tiper.vigil.rtsp.server.RtspServer
import io.github.tiper.vigil.video.NalType
import io.github.tiper.vigil.video.nalType
import io.github.tiper.vigil.video.splitAnnexB
import java.nio.ByteBuffer
import kotlinx.coroutines.CompletableDeferred

/** Hands what the encoder makes to [server], on the camera's thread; what goes wrong completes [broken]. */
internal class EncoderOutput(private val server: RtspServer, private val broken: CompletableDeferred<Nothing>) : MediaCodec.Callback() {
    /** From the camera's clock, which starts wherever, to the time of day, which viewers line sound up by. */
    private var clockOffset = Long.MIN_VALUE
    private val keyframes = Keyframes()

    /** Where each picture is copied out of the encoder to, before it's split: one for them all, as they come one at a time. */
    private var scratch = ByteArray(0)

    override fun onInputBufferAvailable(codec: MediaCodec, index: Int) = Unit

    override fun onOutputBufferAvailable(codec: MediaCodec, index: Int, info: MediaCodec.BufferInfo) {
        try {
            val buffer = codec.getOutputBuffer(index)
            if (buffer != null && info.size > 0) {
                val nals = buffer.nals(info.offset, info.size)
                if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) {
                    learn(nals)
                } else {
                    if (clockOffset == Long.MIN_VALUE) clockOffset = System.currentTimeMillis() * 1000 - info.presentationTimeUs
                    val keyframe = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                    server.videoFrame(nals, info.presentationTimeUs + clockOffset, keyframe)
                    if (keyframes.late(info.presentationTimeUs, keyframe)) codec.requestKeyframe()
                }
            }
            codec.releaseOutputBuffer(index, false)
        } catch (e: IllegalStateException) {
            broken.completeExceptionally(CameraUnavailableException("The encoder stopped", e))
        }
    }

    override fun onOutputFormatChanged(codec: MediaCodec, format: MediaFormat) {
        learn(listOfNotNull(format.getByteBuffer("csd-0"), format.getByteBuffer("csd-1")).flatMap { it.nals(it.position(), it.remaining()) })
    }

    override fun onError(codec: MediaCodec, e: MediaCodec.CodecException) {
        broken.completeExceptionally(CameraUnavailableException("The encoder failed", e))
    }

    private fun learn(nals: List<ByteArray>) {
        val sps = nals.firstOrNull { it.nalType == NalType.SPS } ?: return
        val pps = nals.firstOrNull { it.nalType == NalType.PPS } ?: return
        server.parameterSets(sps, pps)
    }

    /** The NAL units in [size] bytes from [offset], each a copy of its own. */
    private fun ByteBuffer.nals(offset: Int, size: Int): List<ByteArray> {
        if (scratch.size < size) scratch = ByteArray(size + size / 2)
        val copy = duplicate()
        copy.position(offset)
        copy.get(scratch, 0, size)
        return splitAnnexB(scratch, 0, size)
    }
}

/**
 * Notices when an encoder leaves out the keyframes it was told to make every [KEYFRAME_SECONDS].
 * Android 8's own made only the first on a Huawei Y7. A viewer that starts asks for its own, but
 * one that fell behind can only wait for the next.
 */
internal class Keyframes {
    /** When the next is late, by the camera's clock: from the start, as the first picture should be one. */
    private var due = 0L

    /**
     * Whether to ask for one, after the picture taken [atUs] microseconds in. It has twice the time,
     * as encoders that do make them count pictures, and the dark makes those come slower. Below half
     * the rate those are asked too, which only brings their next one forward.
     */
    fun late(atUs: Long, keyframe: Boolean): Boolean {
        if (!keyframe && atUs < due) return false
        due = atUs + 2 * KEYFRAME_SECONDS * 1_000_000L
        return !keyframe
    }
}

/** Makes the next picture a keyframe. */
internal fun MediaCodec.requestKeyframe() {
    try {
        setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
    } catch (_: IllegalStateException) {
        // Stopping, or not started yet: the first picture is a keyframe anyway.
    }
}
