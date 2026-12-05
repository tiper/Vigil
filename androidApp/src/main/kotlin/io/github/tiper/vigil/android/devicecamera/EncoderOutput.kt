package io.github.tiper.vigil.android.devicecamera

import android.media.MediaCodec
import android.media.MediaFormat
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
                    server.videoFrame(nals, info.presentationTimeUs + clockOffset, info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0)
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
