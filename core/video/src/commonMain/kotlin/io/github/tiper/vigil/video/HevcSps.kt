package io.github.tiper.vigil.video

import kotlinx.io.Buffer
import kotlinx.io.readByteArray

/**
 * What an MP4 or a decoder needs to know from an H.265 sequence parameter set (type 33, header
 * included): the picture's size and the profile, tier and level it's coded to.
 */
class HevcSps private constructor(
    val width: Int,
    val height: Int,
    /** general_profile_space through general_level_idc, as coded: 12 bytes. */
    private val profileTierLevel: ByteArray,
    private val chromaFormat: Int,
    private val bitDepthLuma: Int,
    private val bitDepthChroma: Int,
    private val subLayers: Int,
    private val temporalIdNested: Boolean,
    /** Rows coded below the picture and cropped away by the conformance window. */
    val paddingBelow: Int = 0,
) {
    private val profileSpace get() = (profileTierLevel[0].toInt() shr 6) and 3
    private val tier get() = (profileTierLevel[0].toInt() shr 5) and 1
    private val profile get() = profileTierLevel[0].toInt() and 0x1F
    private val level get() = profileTierLevel[11].toInt() and 0xFF

    /** The `hvc1.…` codec string (ISO/IEC 14496-15 E.3), e.g. `hvc1.1.6.L93.B0`, for `MediaSource.addSourceBuffer`. */
    val codecString: String
        get() {
            val compatibility = (1..4).fold(0L) { acc, i -> (acc shl 8) or (profileTierLevel[i].toLong() and 0xFF) }
            // The compatibility flags go in reverse bit order.
            var reversed = 0L
            for (bit in 0 until 32) if (compatibility and (1L shl bit) != 0L) reversed = reversed or (1L shl (31 - bit))
            val constraints = profileTierLevel.copyOfRange(5, 11).map { it.toInt() and 0xFF }.dropLastWhile { it == 0 }
            return buildString {
                append("hvc1.")
                append(listOf("", "A", "B", "C")[profileSpace])
                append(profile)
                append('.').append(reversed.toString(16).uppercase())
                append('.').append(if (tier == 1) 'H' else 'L').append(level)
                for (byte in constraints) append('.').append(byte.toString(16).uppercase())
            }
        }

    /** The HEVCDecoderConfigurationRecord (`hvcC`) for [vps], this SPS and [pps], with 4-byte NAL lengths. */
    fun decoderConfiguration(vps: ByteArray, sps: ByteArray, pps: ByteArray): ByteArray = Buffer().apply {
        writeByte(1) // configurationVersion
        write(profileTierLevel)
        writeShort(0xF000.toShort()) // min_spatial_segmentation_idc 0
        writeByte(0xFC.toByte()) // parallelismType unknown
        writeByte((0xFC or chromaFormat).toByte())
        writeByte((0xF8 or (bitDepthLuma - 8)).toByte())
        writeByte((0xF8 or (bitDepthChroma - 8)).toByte())
        writeShort(0) // avgFrameRate unknown
        writeByte(((subLayers shl 3) or ((if (temporalIdNested) 1 else 0) shl 2) or 3).toByte())
        writeByte(3) // three arrays, one NAL unit each
        for ((type, nal) in listOf(HevcNal.VPS to vps, HevcNal.SPS to sps, HevcNal.PPS to pps)) {
            writeByte((0x80 or type).toByte()) // complete
            writeShort(1)
            writeShort(nal.size.toShort())
            write(nal)
        }
    }.readByteArray()

    companion object {
        fun parse(sps: ByteArray): HevcSps {
            val r = BitReader(sps, from = 2)
            r.bits(4) // sps_video_parameter_set_id
            val maxSubLayersMinus1 = r.bits(3)
            val temporalIdNested = r.bits(1) == 1
            val profileTierLevel = ByteArray(12) { r.bits(8).toByte() }
            val subLayerProfile = BooleanArray(maxSubLayersMinus1)
            val subLayerLevel = BooleanArray(maxSubLayersMinus1)
            for (i in 0 until maxSubLayersMinus1) {
                subLayerProfile[i] = r.bits(1) == 1
                subLayerLevel[i] = r.bits(1) == 1
            }
            if (maxSubLayersMinus1 > 0) repeat(8 - maxSubLayersMinus1) { r.bits(2) }
            for (i in 0 until maxSubLayersMinus1) {
                if (subLayerProfile[i]) repeat(11) { r.bits(8) }
                if (subLayerLevel[i]) r.bits(8)
            }
            r.ue() // sps_seq_parameter_set_id
            val chromaFormat = r.ue()
            if (chromaFormat == 3) r.bits(1) // separate_colour_plane_flag
            var width = r.ue()
            var height = r.ue()
            var paddingBelow = 0
            if (r.bits(1) == 1) { // conformance window, in chroma samples
                val unitX = if (chromaFormat == 1 || chromaFormat == 2) 2 else 1
                val unitY = if (chromaFormat == 1) 2 else 1
                width -= (r.ue() + r.ue()) * unitX
                val top = r.ue()
                val bottom = r.ue()
                height -= (top + bottom) * unitY
                paddingBelow = bottom * unitY
            }
            val bitDepthLuma = r.ue() + 8
            val bitDepthChroma = r.ue() + 8
            return HevcSps(width, height, profileTierLevel, chromaFormat, bitDepthLuma, bitDepthChroma, maxSubLayersMinus1 + 1, temporalIdNested, paddingBelow)
        }
    }
}

/** How many rows [sps] codes below the picture, hidden by its crop. */
fun paddingBelow(codec: VideoCodec, sps: ByteArray): Int = when (codec) {
    VideoCodec.H264 -> SpsInfo.parse(sps).paddingBelow
    VideoCodec.H265 -> HevcSps.parse(sps).paddingBelow
}

/** The picture size [sps] codes, for either codec. */
fun pictureSize(codec: VideoCodec, sps: ByteArray): Pair<Int, Int> = when (codec) {
    VideoCodec.H264 -> SpsInfo.parse(sps).let { it.width to it.height }
    VideoCodec.H265 -> HevcSps.parse(sps).let { it.width to it.height }
}
