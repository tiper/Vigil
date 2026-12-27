package io.github.tiper.vigil.ui.files

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CappedTextTest {
    @Test
    fun readsAFileUpToTheCap() {
        val text = "é".repeat(MAX_TEXT_FILE_BYTES / 2)
        assertEquals(text, readCappedText(source(text.encodeToByteArray())))
    }

    @Test
    fun refusesAFileOverTheCap() {
        assertNull(readCappedText(source(ByteArray(MAX_TEXT_FILE_BYTES + 1) { 'a'.code.toByte() })))
    }

    @Test
    fun stopsReadingOnceItPassesTheCap() {
        var given = 0
        val endless = { buffer: ByteArray, offset: Int, length: Int -> given += length; buffer.fill(0, offset, offset + length); length }
        assertNull(readCappedText(endless))
        assertEquals(MAX_TEXT_FILE_BYTES + 1, given)
    }

    @Test
    fun readsAnEmptyFile() {
        assertEquals("", readCappedText(source(ByteArray(0))))
    }

    /** Hands [bytes] over a few at a time, as a slow provider does. */
    private fun source(bytes: ByteArray): (ByteArray, Int, Int) -> Int {
        var position = 0
        return { buffer, offset, length ->
            if (position == bytes.size) {
                -1
            } else {
                val count = minOf(length, 1000, bytes.size - position)
                bytes.copyInto(buffer, offset, position, position + count)
                position += count
                count
            }
        }
    }
}
