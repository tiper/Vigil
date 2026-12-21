package io.github.tiper.vigil.video

import kotlinx.io.Buffer
import kotlinx.io.readByteArray

/** What an MP4 or a decoder needs to know from a sequence parameter set. */
class SpsInfo(
    val width: Int,
    val height: Int,
    /** Rows coded below the picture and cropped away: padding to whole macroblocks. */
    val paddingBelow: Int = 0,
) {
    companion object {
        /** Reads an SPS NAL unit (type 7, header byte included). */
        fun parse(sps: ByteArray): SpsInfo {
            val r = BitReader(sps, from = 1)
            val profile = r.bits(8)
            r.bits(16) // constraint flags, level
            r.ue() // seq_parameter_set_id
            var chromaFormat = 1
            if (profile in HIGH_PROFILES) {
                chromaFormat = r.ue()
                if (chromaFormat == 3) r.bits(1)
                r.ue() // bit_depth_luma
                r.ue() // bit_depth_chroma
                r.bits(1) // qpprime_y_zero_transform_bypass
                if (r.bits(1) == 1) skipScalingLists(r, if (chromaFormat != 3) 8 else 12)
            }
            r.ue() // log2_max_frame_num
            when (r.ue()) { // pic_order_cnt_type
                0 -> r.ue()
                1 -> {
                    r.bits(1)
                    r.se()
                    r.se()
                    // Only while there's data: a count of billions would read on past the end until
                    // the bit count overflows and the read throws.
                    var offsets = r.ue()
                    while (offsets-- > 0 && !r.exhausted) r.se()
                }
            }
            r.ue() // max_num_ref_frames
            r.bits(1) // gaps_in_frame_num_allowed
            val widthInMbs = r.ue() + 1
            val heightInMapUnits = r.ue() + 1
            val frameMbsOnly = r.bits(1)
            if (frameMbsOnly == 0) r.bits(1) // mb_adaptive_frame_field
            r.bits(1) // direct_8x8_inference
            var crop = IntArray(4)
            if (r.bits(1) == 1) crop = IntArray(4) { r.ue() }
            val cropUnitX = if (chromaFormat == 0 || chromaFormat == 3) 1 else 2
            val cropUnitY = (if (chromaFormat == 1) 2 else 1) * (2 - frameMbsOnly)
            return SpsInfo(
                width = widthInMbs * 16 - (crop[0] + crop[1]) * cropUnitX,
                height = (2 - frameMbsOnly) * heightInMapUnits * 16 - (crop[2] + crop[3]) * cropUnitY,
                paddingBelow = crop[3] * cropUnitY,
            )
        }

        /** The `avc1.PPCCLL` codec string, e.g. for `MediaSource.addSourceBuffer`. */
        fun codecString(sps: ByteArray): String =
            "avc1." + (1..3).joinToString("") { (sps[it].toInt() and 0xFF).toString(16).padStart(2, '0') }

        private val HIGH_PROFILES = setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)

        private fun skipScalingLists(r: BitReader, count: Int) {
            for (i in 0 until count) {
                if (r.bits(1) == 0) continue
                var last = 8
                var next = 8
                repeat(if (i < 6) 16 else 64) {
                    if (next != 0) next = (last + r.se() + 256) % 256
                    if (next != 0) last = next
                }
            }
        }
    }
}

/** Reads bits, skipping emulation-prevention bytes (`00 00 03`). */
class BitReader(source: ByteArray, from: Int) {
    private val bytes: ByteArray = run {
        val out = Buffer()
        var zeros = 0
        for (i in from until source.size) {
            val b = source[i].toInt() and 0xFF
            if (zeros >= 2 && b == 3) {
                zeros = 0
                continue
            }
            zeros = if (b == 0) zeros + 1 else 0
            out.writeByte(b.toByte())
        }
        out.readByteArray()
    }
    private var position = 0

    /** Whether every bit has been read; past that, reads give zeros. */
    val exhausted get() = position >= bytes.size * 8

    fun bits(count: Int): Int {
        var value = 0
        repeat(count) {
            val byte = if (position shr 3 < bytes.size) bytes[position shr 3].toInt() else 0
            value = (value shl 1) or ((byte shr (7 - (position and 7))) and 1)
            position++
        }
        return value
    }

    fun ue(): Int {
        var zeros = 0
        while (bits(1) == 0 && zeros < 31) zeros++
        return (1 shl zeros) - 1 + bits(zeros)
    }

    fun se(): Int {
        val value = ue()
        return if (value and 1 == 1) (value + 1) / 2 else -(value / 2)
    }
}
