package io.github.tiper.vigil.video

/** How a piece of a camera's sound is encoded. */
sealed interface AudioFormat {
    val sampleRate: Int
    val channels: Int

    /** How long a piece of sound of this format lasts, in samples. */
    fun samples(data: ByteArray): Int

    /** 16-bit signed little-endian samples, channels interleaved. G.711 and L16 arrive decoded to this. */
    data class Pcm16(override val sampleRate: Int, override val channels: Int) : AudioFormat {
        override fun samples(data: ByteArray) = data.size / (2 * channels)
    }

    /** A format that needs a decoder, one frame or packet to a piece. */
    sealed interface Compressed : AudioFormat

    /** One raw AAC frame per piece; [config] is its AudioSpecificConfig. */
    class Aac(override val sampleRate: Int, override val channels: Int, val config: ByteArray) : Compressed {
        override fun samples(data: ByteArray) = 1024

        override fun equals(other: Any?) =
            other is Aac && sampleRate == other.sampleRate && channels == other.channels && config.contentEquals(other.config)

        override fun hashCode() = (sampleRate * 31 + channels) * 31 + config.contentHashCode()
    }

    /** One Opus packet per piece. Opus always counts time at 48 kHz, whatever was recorded. */
    data class Opus(override val channels: Int) : Compressed {
        override val sampleRate: Int get() = 48_000

        /** From the packet's table of contents (RFC 6716, 3.1). */
        override fun samples(data: ByteArray): Int {
            val toc = data.firstOrNull()?.toInt()?.and(0xFF) ?: return 0
            val config = toc shr 3
            val perFrame = when {
                config < 12 -> intArrayOf(480, 960, 1920, 2880)[config and 3] // SILK: 10 to 60 ms
                config < 16 -> if (config and 1 == 0) 480 else 960 // Hybrid: 10 or 20 ms
                else -> 120 shl (config and 3) // CELT: 2.5 to 20 ms
            }
            val frames = when (toc and 3) {
                0 -> 1
                3 -> data.getOrNull(1)?.toInt()?.and(0x3F) ?: 0
                else -> 2
            }
            return perFrame * frames
        }
    }
}
