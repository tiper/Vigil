package io.github.tiper.vigil.ui.feed

import android.media.MediaCodec
import android.media.MediaFormat
import io.github.tiper.vigil.video.AudioFormat
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Decodes AAC and Opus to 16-bit PCM with [MediaCodec], opening a decoder again when the format changes. */
internal class MediaCodecAudio : AutoCloseable {
    private var decoder: MediaCodec? = null
    private var decoderFormat: AudioFormat.Compressed? = null
    private var decodedFormat: Pair<Int, Int>? = null
    private val info = MediaCodec.BufferInfo()
    private var presentationUs = 0L

    /** Decodes [frame], handing what comes out to [pcm] with its sample rate and channel count. Throws if the decoder fails. */
    fun decode(frame: ByteArray, format: AudioFormat.Compressed, pcm: (ByteArray, Int, Int) -> Unit) {
        if (format != decoderFormat) {
            close()
            val mediaFormat = format.mediaFormat()
            decoder = MediaCodec.createDecoderByType(mediaFormat.getString(MediaFormat.KEY_MIME)!!).also { created ->
                try {
                    created.configure(mediaFormat, null, null, 0)
                    created.start()
                } catch (e: RuntimeException) {
                    created.release()
                    throw e
                }
            }
            decoderFormat = format
            decodedFormat = format.sampleRate to format.channels
        }
        val codec = checkNotNull(decoder)
        val input = codec.dequeueInputBuffer(INPUT_TIMEOUT_US)
        if (input >= 0) {
            codec.getInputBuffer(input)!!.apply { clear() }.put(frame)
            codec.queueInputBuffer(input, 0, frame.size, presentationUs, 0)
            presentationUs += format.samples(frame) * 1_000_000L / format.sampleRate
        }
        while (true) {
            val output = codec.dequeueOutputBuffer(info, 0)
            when {
                output >= 0 -> {
                    val decoded = ByteArray(info.size)
                    codec.getOutputBuffer(output)!!.apply { position(info.offset) }.get(decoded)
                    codec.releaseOutputBuffer(output, false)
                    val (rate, channels) = checkNotNull(decodedFormat)
                    pcm(decoded, rate, channels)
                }
                output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> codec.outputFormat.let {
                    decodedFormat = it.getInteger(MediaFormat.KEY_SAMPLE_RATE) to it.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                }
                else -> return
            }
        }
    }

    private fun AudioFormat.Compressed.mediaFormat(): MediaFormat = when (this) {
        is AudioFormat.Aac -> MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
            setByteBuffer("csd-0", ByteBuffer.wrap(config))
            setInteger(MediaFormat.KEY_IS_ADTS, 0)
        }
        is AudioFormat.Opus -> MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, sampleRate, channels).apply {
            setByteBuffer("csd-0", opusHead(channels, sampleRate))
            setByteBuffer("csd-1", nanoseconds(0)) // pre-skip
            setByteBuffer("csd-2", nanoseconds(OPUS_SEEK_PREROLL_NS))
        }
    }

    /** The identification header Opus's decoder starts from (RFC 7845, 5.1), which RTP doesn't carry. */
    private fun opusHead(channels: Int, sampleRate: Int): ByteBuffer = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("OpusHead".encodeToByteArray())
        put(1).put(channels.toByte())
        putShort(0) // pre-skip
        putInt(sampleRate)
        putShort(0) // output gain
        put(0) // channel mapping family
        flip()
    }

    private fun nanoseconds(value: Long): ByteBuffer = ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).putLong(value).apply { flip() }

    override fun close() {
        decoder?.release()
        decoder = null
        decoderFormat = null
    }

    private companion object {
        const val INPUT_TIMEOUT_US = 10_000L
        const val OPUS_SEEK_PREROLL_NS = 80_000_000L
    }
}
