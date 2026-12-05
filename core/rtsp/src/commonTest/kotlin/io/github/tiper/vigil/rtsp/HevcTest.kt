package io.github.tiper.vigil.rtsp

import io.github.tiper.vigil.video.HevcNal
import io.github.tiper.vigil.video.HevcSps
import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.hevcNalType
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.io.Buffer
import kotlinx.io.readByteArray

/** Parameter sets from libx265 (Main profile, 1280×720), as the fake camera sends them. */
class HevcTest {
    private val vps = Base64.decode("QAEMAf//AWAAAAMAkAAAAwAAAwBdkoCQ")
    private val sps = Base64.decode("QgEBAWAAAAMAkAAAAwAAAwBdoAKAgC0WWSpJMrwFoCAAAAMAIAAAAwFB")
    private val pps = Base64.decode("RAHBcrRiQA==")
    private val rtp = RtpPackets()

    @Test
    fun readsTheSequenceParameterSet() {
        val info = HevcSps.parse(sps)
        assertEquals(1280 to 720, info.width to info.height)
        assertEquals("hvc1.1.6.L93.90", info.codecString)
        val record = info.decoderConfiguration(vps, sps, pps)
        assertEquals(1, record[0].toInt())
        assertEquals(0x01, record[1].toInt()) // profile space 0, main tier, Main profile
        assertEquals(3, record[22].toInt()) // three arrays
    }

    @Test
    fun findsTheH265TrackInSdp() {
        val sdp = listOf(
            "v=0", "s=Camera", "t=0 0",
            "m=video 0 RTP/AVP 96", "a=rtpmap:96 H265/90000",
            "a=fmtp:96 sprop-vps=QAEMAf//AWAAAAMAkAAAAwAAAwBdkoCQ;sprop-sps=QgEBAWAAAAMAkAAAAwAAAwBdoAKAgC0WWSpJMrwFoCAAAAMAIAAAAwFB;sprop-pps=RAHBcrRiQA==",
            "a=control:track1",
        ).joinToString("\r\n")
        val track = VideoTrack.fromSdp(sdp)!!
        assertEquals(VideoCodec.H265, track.codec)
        assertEquals(listOf(HevcNal.VPS, HevcNal.SPS, HevcNal.PPS), track.parameterSets.map { it.hevcNalType })
    }

    @Test
    fun reassemblesAggregatedAndFragmentedUnits() {
        val depacketizer = VideoDepacketizer(VideoCodec.H265)
        val keyframe = hevcNal(IDR_W_RADL, 500)
        val packets = listOf(aggregation(0, listOf(vps, sps, pps))) + fragments(0, keyframe, 200) +
            listOf(rtp.packet(3000, hevcNal(TRAIL_R, 80), marker = true))
        val frames = packets.flatMap(depacketizer::push)

        assertEquals(2, frames.size)
        assertTrue(frames[0].isKeyframe)
        assertEquals(VideoCodec.H265, frames[0].codec)
        assertEquals(listOf(HevcNal.VPS, HevcNal.SPS, HevcNal.PPS, IDR_W_RADL), frames[0].nals.map { it.hevcNalType })
        assertContentEquals(keyframe, frames[0].nals[3])
        assertEquals(3, frames[0].parameterSets!!.size)
        assertEquals(listOf(TRAIL_R), frames[1].nals.map { it.hevcNalType })
    }

    @Test
    fun writesAnHvc1InitSegment() {
        val init = Fmp4.initSegment(VideoCodec.H265, listOf(vps, sps, pps))
        assertTrue(init.decodeToString(throwOnInvalidSequence = false).let { "hvc1" in it && "hvcC" in it })
        assertEquals("hvc1.1.6.L93.90", Fmp4.codecs(VideoCodec.H265, listOf(vps, sps, pps), null))
    }

    private fun hevcNal(type: Int, size: Int) = ByteArray(size) {
        when (it) {
            0 -> (type shl 1).toByte()
            1 -> 1
            else -> (it % 251).toByte()
        }
    }

    private fun aggregation(timestamp: Long, nals: List<ByteArray>): ByteArray = rtp.packet(
        timestamp,
        Buffer().apply {
            writeByte((HevcNal.AGGREGATION shl 1).toByte())
            writeByte(1)
            for (nal in nals) {
                writeShort(nal.size.toShort())
                write(nal)
            }
        }.readByteArray(),
        marker = false,
    )

    private fun fragments(timestamp: Long, nal: ByteArray, size: Int): List<ByteArray> {
        val chunks = nal.copyOfRange(2, nal.size).toList().chunked(size)
        return chunks.mapIndexed { i, chunk ->
            var header = nal.hevcNalType
            if (i == 0) header = header or 0x80
            if (i == chunks.lastIndex) header = header or 0x40
            val payload = byteArrayOf(((nal[0].toInt() and 0x81) or (HevcNal.FRAGMENT shl 1)).toByte(), nal[1], header.toByte()) + chunk.toByteArray()
            rtp.packet(timestamp, payload, marker = i == chunks.lastIndex)
        }
    }

    private companion object {
        const val TRAIL_R = 1
        const val IDR_W_RADL = 19
    }
}
