package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.service.SoundDecoder
import io.github.tiper.vigil.video.AudioFormat

actual val platformSoundDecoder: SoundDecoder = object : SoundDecoder {
    override val isAvailable = true

    override fun open(): SoundDecoder.Decoding = object : SoundDecoder.Decoding {
        private var decoder: AudioDecoder? = null
        private var decoderFormat: AudioFormat.Compressed? = null

        override fun decode(chunk: AudioChunk): AudioChunk? = when (val format = chunk.format) {
            is AudioFormat.Pcm16 -> chunk
            is AudioFormat.Compressed -> {
                if (format != decoderFormat) {
                    decoder?.close()
                    decoder = AudioDecoder.open(format)
                    decoderFormat = format
                }
                decoder?.let { sound -> sound.decode(chunk.data)?.let { AudioChunk(AudioFormat.Pcm16(sound.sampleRate, sound.channels), it) } }
            }
        }

        override fun close() {
            decoder?.close()
            decoder = null
            decoderFormat = null
        }
    }
}
