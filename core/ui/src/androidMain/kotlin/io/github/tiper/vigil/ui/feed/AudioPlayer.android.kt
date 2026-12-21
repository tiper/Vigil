package io.github.tiper.vigil.ui.feed

import android.media.AudioAttributes
import android.media.AudioTrack
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.video.AudioFormat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import android.media.AudioFormat as PlatformAudioFormat

@Composable
internal actual fun PlatformAudioPlayer(audio: Flow<AudioChunk>) {
    LaunchedEffect(audio) { withContext(Dispatchers.IO) { Speaker().use { speaker -> audio.collect(speaker::play) } } }
}

/** Plays PCM through an [AudioTrack], decoding AAC and Opus with [MediaCodecAudio] first. */
private class Speaker : AutoCloseable {
    private var track: AudioTrack? = null
    private var trackFormat: Pair<Int, Int>? = null
    private val decoder = MediaCodecAudio()

    fun play(chunk: AudioChunk) {
        try {
            when (val format = chunk.format) {
                is AudioFormat.Pcm16 -> write(chunk.data, chunk.data.size, format.sampleRate, format.channels)
                is AudioFormat.Compressed -> decoder.decode(chunk.data, format) { pcm, rate, channels -> write(pcm, pcm.size, rate, channels) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A chunk the decoder or the audio output couldn't take: start them again.
            close()
        }
    }

    private fun write(pcm: ByteArray, size: Int, sampleRate: Int, channels: Int) {
        if (trackFormat != sampleRate to channels) {
            track?.release()
            track = newTrack(sampleRate, channels).apply { play() }
            trackFormat = sampleRate to channels
        }
        // Without blocking: when the track is full the chunk is late, so it's dropped.
        checkNotNull(track).write(pcm, 0, size, AudioTrack.WRITE_NON_BLOCKING)
    }

    private fun newTrack(sampleRate: Int, channels: Int): AudioTrack {
        val channelMask = if (channels >= 2) PlatformAudioFormat.CHANNEL_OUT_STEREO else PlatformAudioFormat.CHANNEL_OUT_MONO
        val minimum = AudioTrack.getMinBufferSize(sampleRate, channelMask, PlatformAudioFormat.ENCODING_PCM_16BIT)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            .setAudioFormat(
                PlatformAudioFormat.Builder()
                    .setEncoding(PlatformAudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(channelMask)
                    .build(),
            )
            .setBufferSizeInBytes(maxOf(minimum, sampleRate * channels * 2 * MAX_LATENCY_MS / 1000))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    override fun close() {
        track?.release()
        track = null
        trackFormat = null
        decoder.close()
    }
}
