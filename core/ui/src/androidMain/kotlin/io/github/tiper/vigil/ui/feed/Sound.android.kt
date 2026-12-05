package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.service.SoundDecoder
import io.github.tiper.vigil.video.AudioFormat

actual val platformSoundDecoder: SoundDecoder = object : SoundDecoder {
    override val isAvailable = true

    override fun open(): SoundDecoder.Decoding = object : SoundDecoder.Decoding {
        private val decoder = MediaCodecAudio()

        override fun decode(chunk: AudioChunk): AudioChunk? = when (val format = chunk.format) {
            is AudioFormat.Pcm16 -> chunk
            is AudioFormat.Compressed -> try {
                var decoded: AudioChunk? = null
                decoder.decode(chunk.data, format) { pcm, rate, channels ->
                    decoded = AudioChunk(AudioFormat.Pcm16(rate, channels), decoded?.data?.plus(pcm) ?: pcm)
                }
                decoded
            } catch (_: Exception) {
                // Opened again with the next chunk.
                decoder.close()
                null
            }
        }

        override fun close() = decoder.close()
    }
}
