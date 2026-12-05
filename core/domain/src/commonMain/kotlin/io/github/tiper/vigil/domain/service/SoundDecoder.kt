package io.github.tiper.vigil.domain.service

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.video.AudioFormat

/** Turns a camera's sound into samples, for listening to cameras nothing is playing. */
interface SoundDecoder {
    /** Whether this platform receives cameras' sound at all; browsers don't. */
    val isAvailable: Boolean

    /** A decoder for one camera's sound, which may change format as the camera reconnects. */
    fun open(): Decoding

    interface Decoding : AutoCloseable {
        /**
         * [chunk] as 16-bit PCM, or `null` while the decoder fills up or if it can't. Compressed
         * sound needs the platform's decoder; PCM comes back as it is.
         */
        fun decode(chunk: AudioChunk): AudioChunk?
    }
}

/** A [SoundDecoder.Decoding] for platforms without a decoder of their own, which hears only PCM. */
object PcmOnly : SoundDecoder.Decoding {
    override fun decode(chunk: AudioChunk): AudioChunk? = chunk.takeIf { it.format is AudioFormat.Pcm16 }

    override fun close() = Unit
}
