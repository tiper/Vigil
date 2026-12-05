package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.video.AudioFormat
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpeakerTest {
    @Test
    fun playsPcmAndAac() {
        val speaker = Speaker()
        repeat(10) { speaker.play(AudioChunk(AudioFormat.Pcm16(8000, 1), ByteArray(320))) }
        assertTrue(speaker.isOpen)

        // Switching format opens a new queue.
        val aac = AudioFormat.Aac(16000, 1, byteArrayOf(0x14, 0x08))
        repeat(10) { speaker.play(AudioChunk(aac, AAC_FRAME)) }
        assertTrue(speaker.isOpen)

        repeat(10) { speaker.play(AudioChunk(AudioFormat.Opus(2), OPUS_PACKET)) }
        assertTrue(speaker.isOpen)

        speaker.close()
        assertFalse(speaker.isOpen)
    }

    internal companion object {
        /** 20 ms of a 1 kHz tone. */
        val OPUS_PACKET = "789c5e22164f20ba396a5282a41c7a385bba03c6314a3dfa88cdc1b637c6abe57b319dc5f08d4968e3d5d4482d1bc2c6ea406f23f7e2b8383e7fc7f888dbeb364e8ab92abb8db0".chunked(2).map { it.toInt(16).toByte() }.toByteArray()

        /** One frame of an 880 Hz tone: AAC-LC, 16 kHz, mono. */
        val AAC_FRAME = (
            "00f29fb632613a44d18e120bb31c2318fb7afff0ffcfeaee4d68f38f7f9fff8bff3fd7a1ad6f57c7f6f9fff6ffe7efa8d6a53d8707baee7b" +
                "adcee91a4cb44b48dd23741aadfbd878a1ef4d15a959a532d4d2a695f16d0df260606d0c0c0c0c0c0c0c0c3818d834a0d7ab831b51b452" +
                "deae0c0c4818dca6e031040002a1c67a1653bd5674ab5d756e8a267c5d75ed191af5f79dde83bda17fbcfe81fd0c6ef5fd047cdaeef71e82" +
                "3c52af3f10bf93037f965ff2ca6e596596506965965965965440c88dcb2cb2cb540151a615e6120a2801005ebe871c7c1b156c65b19686cf" +
                "07160e2ed0bed1bd64fda4fb49f50d905b0de833206066650303951ca06062fc15ae6ab6ea33855298a33c3aa5ad8f5b80"
            ).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
    }
}
