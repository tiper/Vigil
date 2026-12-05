package io.github.tiper.vigil.video

import kotlin.test.Test
import kotlin.test.assertEquals

class PaddingTest {
    @Test
    fun aStreamCodedTallerThanItsPictureHasPaddingBelow() {
        // 640×368 coded, crop_bottom 8: as the Yi Dome's sub stream is.
        val sps = hex("6742c016d900a02ff97011000003000100000300140f162e48")

        assertEquals(640 to 360, pictureSize(VideoCodec.H264, sps))
        assertEquals(8, paddingBelow(VideoCodec.H264, sps))
    }

    @Test
    fun aStreamWithoutACropHasNone() {
        val sps = hex("6742c016d900a02fb011000003000100000300140f162e48")

        assertEquals(640 to 368, pictureSize(VideoCodec.H264, sps))
        assertEquals(0, paddingBelow(VideoCodec.H264, sps))
    }

    private fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
