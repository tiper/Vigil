package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.video.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.SourceDataLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import javax.sound.sampled.AudioFormat as PlatformAudioFormat

@Composable
internal actual fun PlatformAudioPlayer(audio: Flow<AudioChunk>) {
    LaunchedEffect(audio) { withContext(Dispatchers.IO) { Speaker().use { speaker -> audio.collect(speaker::play) } } }
}

/** Plays PCM through a [SourceDataLine], decoding AAC and Opus first. */
internal class Speaker : AutoCloseable {
    private var line: SourceDataLine? = null
    private var lineFormat: Pair<Int, Int>? = null
    private var decoder: AudioDecoder? = null
    private var decoderFormat: AudioFormat.Compressed? = null

    fun play(chunk: AudioChunk) {
        when (val format = chunk.format) {
            is AudioFormat.Pcm16 -> write(chunk.data, format.sampleRate, format.channels)
            is AudioFormat.Compressed -> {
                if (format != decoderFormat) {
                    decoder?.close()
                    decoder = AudioDecoder.open(format)
                    decoderFormat = format
                }
                val sound = decoder ?: return
                sound.decode(chunk.data)?.let { write(it, sound.sampleRate, sound.channels) }
            }
        }
    }

    private fun write(pcm: ByteArray, sampleRate: Int, channels: Int) {
        if (lineFormat != sampleRate to channels) {
            line?.close()
            line = open(sampleRate, channels)
            lineFormat = sampleRate to channels
        }
        // Without blocking: when the line is full the chunk is late, so it's dropped.
        line?.let { if (it.available() >= pcm.size) it.write(pcm, 0, pcm.size) }
    }

    /** A running line, or `null` if this computer has none for this format: the chunks then go nowhere. */
    private fun open(sampleRate: Int, channels: Int): SourceDataLine? {
        val format = PlatformAudioFormat(sampleRate.toFloat(), 16, channels, true, false)
        return try {
            AudioSystem.getSourceDataLine(format).apply {
                open(format, sampleRate * channels * 2 * MAX_LATENCY_MS / 1000)
                start()
            }
        } catch (_: LineUnavailableException) {
            null
        } catch (_: IllegalArgumentException) {
            null // No speakers.
        }
    }

    override fun close() {
        line?.close()
        decoder?.close()
    }
}
