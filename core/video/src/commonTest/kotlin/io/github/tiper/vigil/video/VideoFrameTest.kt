package io.github.tiper.vigil.video

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class VideoFrameTest {
    private val empty = ByteArray(0)

    @Test
    fun findsH264ParameterSetsPastAnEmptyUnit() {
        val sps = byteArrayOf(0x67, 1)
        val pps = byteArrayOf(0x68, 2)
        val frame = VideoFrame(listOf(empty, sps, empty, pps, byteArrayOf(0x65, 3)), 0, isKeyframe = true)
        assertEquals(listOf(sps, pps), frame.parameterSets)
    }

    @Test
    fun findsH265ParameterSetsPastAnEmptyUnit() {
        val vps = byteArrayOf(0x40, 1)
        val sps = byteArrayOf(0x42, 1)
        val pps = byteArrayOf(0x44, 1)
        val frame = VideoFrame(listOf(empty, vps, empty, sps, empty, pps, byteArrayOf(0x26, 1)), 0, isKeyframe = true, VideoCodec.H265)
        assertEquals(listOf(vps, sps, pps), frame.parameterSets)
    }

    @Test
    fun leavesEmptyUnitsOutOfThePictureData() {
        val h264 = VideoFrame(listOf(empty, byteArrayOf(0x65, 3)), 0, isKeyframe = true)
        assertContentEquals(byteArrayOf(0, 0, 0, 2, 0x65, 3), h264.lengthPrefixed())
        val h265 = VideoFrame(listOf(empty, byteArrayOf(0x26, 1)), 0, isKeyframe = true, VideoCodec.H265)
        assertContentEquals(byteArrayOf(0, 0, 0, 2, 0x26, 1), h265.lengthPrefixed())
    }

    @Test
    fun prefixesEachPictureWithItsBigEndianLength() {
        val long = ByteArray(0x0102) { 0x41 }
        val h264 = VideoFrame(listOf(byteArrayOf(0x67, 1), byteArrayOf(0x68, 2), byteArrayOf(0x06, 9), byteArrayOf(0x65, 3), long), 0, isKeyframe = true)
        val expected = byteArrayOf(0, 0, 0, 2, 0x65, 3, 0, 0, 1, 2) + long
        assertContentEquals(expected, h264.lengthPrefixed())
        assertEquals(expected.size, h264.lengthPrefixedSize)

        val h265 = VideoFrame(listOf(byteArrayOf(0x40, 1), byteArrayOf(0x4E, 1), byteArrayOf(0x26, 1), byteArrayOf(0x02, 1, 7)), 0, isKeyframe = true, VideoCodec.H265)
        assertContentEquals(byteArrayOf(0, 0, 0, 2, 0x26, 1, 0, 0, 0, 3, 0x02, 1, 7), h265.lengthPrefixed())
        assertEquals(13, h265.lengthPrefixedSize)
    }

    @Test
    fun anEmptyUnitIsOfNoKind() {
        for (codec in VideoCodec.entries) {
            assertFalse(codec.isParameterSet(empty), "$codec")
            assertFalse(codec.isPicture(empty), "$codec")
            assertFalse(codec.isKeyframe(empty), "$codec")
        }
    }
}
