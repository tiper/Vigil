package io.github.tiper.vigil.video

import kotlin.test.Test
import kotlin.test.assertEquals

class AnnexBTest {
    @Test
    fun splitsAtStartCodesOfEitherLength() {
        val stream = byteArrayOf(0, 0, 0, 1, 0x67, 1, 2, 0, 0, 1, 0x68, 3, 0, 0, 0, 1, 0x65, 0, 0, 3, 4)
        assertEquals(
            listOf(listOf<Byte>(0x67, 1, 2), listOf<Byte>(0x68, 3), listOf<Byte>(0x65, 0, 0, 3, 4)),
            splitAnnexB(stream).map { it.toList() },
        )
    }

    @Test
    fun readsOnlyTheBytesGiven() {
        val stream = byteArrayOf(9, 9, 0, 0, 1, 0x41, 5, 6, 0, 0, 1, 0x41)
        assertEquals(listOf(listOf<Byte>(0x41, 5, 6)), splitAnnexB(stream, offset = 2, length = 6).map { it.toList() })
        assertEquals(emptyList(), splitAnnexB(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun aFrameRoundTrips() {
        val frame = VideoFrame(listOf(byteArrayOf(0x67, 1), byteArrayOf(0x65, 2, 3)), 0, isKeyframe = true)
        var stream = ByteArray(0)
        frame.writeAnnexB { stream += it }
        assertEquals(frame.annexBSize, stream.size)
        assertEquals(frame.nals.map { it.toList() }, splitAnnexB(stream).map { it.toList() })
    }
}
