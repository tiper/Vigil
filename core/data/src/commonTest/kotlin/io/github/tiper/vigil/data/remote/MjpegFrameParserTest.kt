package io.github.tiper.vigil.data.remote

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MjpegFrameParserTest {
    private val frameA = jpeg(0x01, 0x02, 0x03)
    private val frameB = jpeg(0x04, 0xFF, 0x00, 0x05)

    @Test
    fun extractsFramesBetweenMultipartHeaders() {
        val stream = part(frameA) + part(frameB)

        val frames = MjpegFrameParser().feed(stream)

        assertEquals(2, frames.size)
        assertContentEquals(frameA, frames[0])
        assertContentEquals(frameB, frames[1])
    }

    @Test
    fun reassemblesFramesSplitAtEveryByte() {
        val stream = part(frameA) + part(frameB)
        val parser = MjpegFrameParser()

        val frames = stream.flatMap { parser.feed(byteArrayOf(it)) }

        assertEquals(2, frames.size)
        assertContentEquals(frameA, frames[0])
        assertContentEquals(frameB, frames[1])
    }

    @Test
    fun dropsFrameLargerThanLimit() {
        val parser = MjpegFrameParser(maxFrameBytes = 8)
        val huge = jpeg(*IntArray(32) { 0x11 })

        assertTrue(parser.feed(huge).isEmpty())
        // Recovers on the next frame.
        assertContentEquals(frameA, parser.feed(part(frameA)).single())
    }

    private fun part(jpeg: ByteArray): ByteArray =
        "--boundary\r\nContent-Type: image/jpeg\r\nContent-Length: ${jpeg.size}\r\n\r\n".encodeToByteArray() +
            jpeg + "\r\n".encodeToByteArray()

    private fun jpeg(vararg body: Int): ByteArray =
        byteArrayOf(0xFF.toByte(), 0xD8.toByte()) +
            ByteArray(body.size) { body[it].toByte() } +
            byteArrayOf(0xFF.toByte(), 0xD9.toByte())
}
