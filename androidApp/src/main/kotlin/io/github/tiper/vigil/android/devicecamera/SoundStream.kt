package io.github.tiper.vigil.android.devicecamera

import android.annotation.SuppressLint
import android.media.AudioFormat as AndroidAudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import io.github.tiper.vigil.rtsp.server.RtspServer
import io.github.tiper.vigil.video.AudioFormat
import java.io.IOException
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * The device's microphone, encoded as AAC and handed to [server], until cancelled or the microphone
 * gives out. What it records goes to [heard] too, as it comes, before it's encoded; with no
 * [server], only there, and nothing is encoded for nobody.
 */
internal class SoundStream(
    private val server: RtspServer?,
    private val heard: (pcm: ByteArray, size: Int) -> Unit = { _, _ -> },
) {
    /**
     * Records until cancelled. Viewers go on being offered the sound after that, for the next time
     * it records; a microphone that gave out isn't offered until it records again.
     */
    suspend fun run() {
        record()
        currentCoroutineContext().ensureActive()
        server?.sound(null)
    }

    @SuppressLint("MissingPermission") // The service only starts this with the permission.
    private suspend fun record() = withContext(Dispatchers.IO) {
        var record: AudioRecord? = null
        var codec: MediaCodec? = null
        try {
            val minimum = AudioRecord.getMinBufferSize(RATE, AndroidAudioFormat.CHANNEL_IN_MONO, AndroidAudioFormat.ENCODING_PCM_16BIT)
            if (minimum <= 0) return@withContext
            record = AudioRecord(MediaRecorder.AudioSource.CAMCORDER, RATE, AndroidAudioFormat.CHANNEL_IN_MONO, AndroidAudioFormat.ENCODING_PCM_16BIT, maxOf(minimum * 2, CHUNK * 4))
            if (record.state != AudioRecord.STATE_INITIALIZED) return@withContext
            codec = server?.let { MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC) }
            codec?.configure(
                MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, BIT_RATE)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK)
                },
                null,
                null,
                MediaCodec.CONFIGURE_FLAG_ENCODE,
            )
            codec?.start()
            record.startRecording()
            // Viewers are told of the sound when they connect, which can be before the encoder says the same.
            server?.sound(FORMAT)

            val chunk = ByteArray(CHUNK)
            val info = MediaCodec.BufferInfo()
            var start = 0L
            var samples = 0L
            while (isActive) {
                val read = record.read(chunk, 0, chunk.size)
                if (read < 0) break
                if (read == 0) continue
                heard(chunk, read)
                if (server == null || codec == null) continue
                // By the count of samples, which is steady, unless it has drifted from the time of day the picture goes by.
                val now = System.currentTimeMillis() * 1000 - read / 2 * 1_000_000L / RATE
                if (abs(start + samples * 1_000_000 / RATE - now) > MAX_DRIFT_US) {
                    start = now
                    samples = 0
                }
                val index = codec.dequeueInputBuffer(INPUT_WAIT_US)
                if (index >= 0) {
                    codec.getInputBuffer(index)?.apply {
                        clear()
                        put(chunk, 0, read)
                    }
                    codec.queueInputBuffer(index, 0, read, start + samples * 1_000_000 / RATE, 0)
                }
                samples += read / 2
                while (true) {
                    val out = codec.dequeueOutputBuffer(info, 0)
                    if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        codec.outputFormat.getByteBuffer("csd-0")?.let { config ->
                            server.sound(AudioFormat.Aac(RATE, 1, ByteArray(config.remaining()).also(config.duplicate()::get)))
                        }
                    }
                    if (out < 0) break
                    if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                        codec.getOutputBuffer(out)?.let { buffer ->
                            buffer.position(info.offset)
                            server.soundFrame(ByteArray(info.size).also(buffer::get), info.presentationTimeUs)
                        }
                    }
                    codec.releaseOutputBuffer(out, false)
                }
            }
        } catch (e: CancellationException) { // Which is an IllegalStateException too.
            throw e
        } catch (_: IllegalStateException) {
            // The microphone or the encoder gave out: the picture goes on without sound.
        } catch (_: IllegalArgumentException) {
        } catch (_: IOException) {
        } finally {
            runCatching { record?.stop() }
            runCatching { record?.release() }
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
        }
    }

    companion object {
        /** The one rate every Android microphone records at. */
        const val RATE = 44_100
        private const val BIT_RATE = 64_000

        /** One AAC frame of samples, in bytes. */
        private const val CHUNK = 2048
        private const val INPUT_WAIT_US = 10_000L
        private const val MAX_DRIFT_US = 200_000L

        /** What it records as: AAC-LC at 44.1 kHz with one channel, here as its AudioSpecificConfig. */
        val FORMAT = AudioFormat.Aac(RATE, 1, byteArrayOf(0x12, 0x08))
    }
}
