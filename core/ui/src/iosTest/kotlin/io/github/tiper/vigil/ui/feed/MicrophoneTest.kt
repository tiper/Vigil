package io.github.tiper.vigil.ui.feed

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class MicrophoneTest {
    private fun chunk(name: String, data: ByteArray) =
        name.encodeToByteArray() + byteArrayOf(data.size.toByte(), 0, 0, 0) + data

    private val header = "RIFF".encodeToByteArray() + ByteArray(4) + "WAVE".encodeToByteArray()

    @Test
    fun findsTheSamplesPastOtherChunks() {
        val wav = header + chunk("fmt ", ByteArray(16)) + chunk("FLLR", ByteArray(3)) + byteArrayOf(0) + chunk("data", byteArrayOf(1, 2, 3, 4))
        assertContentEquals(byteArrayOf(1, 2, 3, 4), wavSamples(wav))
    }

    @Test
    fun aFileWithoutSamplesHasNone() {
        assertEquals(0, wavSamples(header + chunk("fmt ", ByteArray(16))).size)
    }
}
