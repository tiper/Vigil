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

    @Test
    fun anOverlongPictureOrderCycleStillEnds() {
        // A cycle of 2^30 - 2 frames, then nothing: each frame reads 62 bits past the end, until the
        // bit count overflows and the read throws. What size comes out doesn't matter, only that it does.
        val sps = bits(
            "01100111", // NAL header: SPS
            "01000010", // profile: baseline
            "0".repeat(16), // constraint flags, level
            "1", // seq_parameter_set_id 0
            "1", // log2_max_frame_num 0
            "010", // pic_order_cnt_type 1
            "1", // delta_pic_order_always_zero
            "1", // offset_for_non_ref_pic 0
            "1", // offset_for_top_to_bottom_field 0
            "0".repeat(29) + "1" + "1".repeat(29), // num_ref_frames_in_pic_order_cnt_cycle 2^30 - 2, with no 00 00 03 in it
        )

        pictureSize(VideoCodec.H264, sps)
    }

    @Test
    fun aPictureOrderCycleLongerThanTheStandardAllowsIsReadWhole() {
        // 256 offsets, one more than the standard allows: what comes after them is still the size.
        val sps = bits(
            "01100111", // NAL header: SPS
            "01000010", // profile: baseline
            "0".repeat(16), // constraint flags, level
            "1", // seq_parameter_set_id 0
            "1", // log2_max_frame_num 0
            "010", // pic_order_cnt_type 1
            "1", // delta_pic_order_always_zero
            "1", // offset_for_non_ref_pic 0
            "1", // offset_for_top_to_bottom_field 0
            "00000000100000001", // num_ref_frames_in_pic_order_cnt_cycle 256
            "1".repeat(256), // each offset 0
            "010", // max_num_ref_frames 1
            "0", // gaps_in_frame_num_allowed
            "00000101000", // pic_width_in_mbs_minus1 39: 640
            "000010111", // pic_height_in_map_units_minus1 22: 368
            "1", // frame_mbs_only
            "1", // direct_8x8_inference
            "0", // frame_cropping
            "1", // stop bit
        )

        assertEquals(640 to 368, pictureSize(VideoCodec.H264, sps))
    }

    private fun bits(vararg fields: String): ByteArray {
        val text = fields.joinToString("")
        return text.padEnd((text.length + 7) / 8 * 8, '0').chunked(8).map { it.toInt(2).toByte() }.toByteArray()
    }

    private fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
