package io.github.tiper.vigil.rtsp

import io.github.tiper.vigil.video.NalType
import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.VideoFrame
import io.github.tiper.vigil.video.nalType
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals

class Fmp4Test {
    private val sps = Base64.decode("Z0LAH9kAUAW7ARAAAAMAEAAAAwFA8YMkgA==")
    private val pps = Base64.decode("aMuDyyA=")

    @Test
    fun initSegmentIsFtypThenMoov() {
        assertEquals(listOf("ftyp", "moov"), topLevelBoxes(Fmp4.initSegment(VideoCodec.H264, listOf(sps, pps))))
    }

    @Test
    fun fragmentPointsAtItsSamples() {
        val picture = RtpPackets.idr(500)
        val bytes = Fmp4.fragment(1, 0, 9000, VideoFrame(listOf(sps, pps, picture), 0, isKeyframe = true))
        assertEquals(listOf("moof", "mdat"), topLevelBoxes(bytes))
        // trun's data offset lands on the first sample: its 4-byte length, then the IDR slice alone.
        val trun = indexOf(bytes, "trun")
        val dataOffset = bytes.u32(trun + 16).toInt() // after size, type, version and flags, sample count
        assertEquals(picture.size.toLong(), bytes.u32(dataOffset))
        assertEquals(NalType.IDR, bytes.copyOfRange(dataOffset + 4, dataOffset + 5).nalType)
        assertEquals(bytes.size, dataOffset + 4 + picture.size)
    }

    private fun topLevelBoxes(bytes: ByteArray): List<String> {
        val types = ArrayList<String>()
        var at = 0
        while (at < bytes.size) {
            types += bytes.decodeToString(at + 4, at + 8)
            at += bytes.u32(at).toInt()
        }
        assertEquals(bytes.size, at)
        return types
    }

    private fun indexOf(bytes: ByteArray, type: String): Int =
        (0..bytes.size - 4).first { bytes.decodeToString(it, it + 4) == type } - 4
}
