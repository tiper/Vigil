package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.video.AudioFormat
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ConvertedSoundTest {
    private fun ByteArray.loudest(): Int = (indices step 2).maxOf { abs(((this[it].toInt() and 0xFF) or (this[it + 1].toInt() shl 8))) }

    @Test
    fun decodesAac() = ConvertedSound().use { sound ->
        val aac = AudioFormat.Aac(16000, 1, byteArrayOf(0x14, 0x08))
        val pcm = List(10) { sound.decode(AudioChunk(aac, SpeakerTest.AAC_FRAME)) }.filterNotNull()

        assertTrue(pcm.isNotEmpty(), "nothing decoded")
        assertEquals(AudioFormat.Pcm16(16000, 1), pcm.first().format)
        assertTrue(pcm.all { it.data.size == 1024 * 2 }, pcm.map { it.data.size }.toString())
        assertTrue(pcm.any { it.data.loudest() > 16 }, "silence")
    }

    @Test
    fun decodesOpus() = ConvertedSound().use { sound ->
        val pcm = List(10) { sound.decode(AudioChunk(AudioFormat.Opus(2), SpeakerTest.OPUS_PACKET)) }.filterNotNull()

        assertTrue(pcm.isNotEmpty(), "nothing decoded")
        assertEquals(AudioFormat.Pcm16(48000, 2), pcm.first().format)
        assertTrue(pcm.any { it.data.loudest() > 16 }, "silence")
    }

    @Test
    fun passesPcmThrough() = ConvertedSound().use { sound ->
        val chunk = AudioChunk(AudioFormat.Pcm16(8000, 1), ByteArray(320))
        assertTrue(sound.decode(chunk) === chunk)
    }
}
