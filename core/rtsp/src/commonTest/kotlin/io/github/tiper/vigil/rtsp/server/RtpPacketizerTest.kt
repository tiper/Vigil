package io.github.tiper.vigil.rtsp.server

import io.github.tiper.vigil.rtsp.RtpPackets.Companion.idr
import io.github.tiper.vigil.rtsp.VideoDepacketizer
import io.github.tiper.vigil.rtsp.u16
import io.github.tiper.vigil.video.NalType
import kotlin.test.Test
import kotlin.test.assertEquals

class RtpPacketizerTest {
    private val sps = byteArrayOf(0x67, 0x42, 0xC0.toByte(), 0x1F, 1, 2, 3)
    private val pps = byteArrayOf(0x68, 0xCB.toByte(), 0x83.toByte())

    @Test
    fun aUnitThatJustFitsGoesWhole() {
        val packets = packets(idr(1400))
        assertEquals(listOf(12 + 1400), packets.map { it.size })
        assertEquals(NalType.IDR, packets.single()[12].toInt() and 0x1F)
    }

    @Test
    fun oneByteMoreGoesInTwoPieces() {
        val packets = packets(idr(1401))
        // The unit's header byte travels in the FU-A headers, so 1400 bytes are left: 1398, then 2.
        assertEquals(listOf(12 + 2 + 1398, 12 + 2 + 2), packets.map { it.size })
        assertEquals(listOf(NalType.FU_A, NalType.FU_A), packets.map { it[12].toInt() and 0x1F })
        assertEquals(listOf(0x80 or NalType.IDR, 0x40 or NalType.IDR), packets.map { it[13].toInt() and 0xFF })
        assertEquals(listOf(false, true), packets.map { it[1].toInt() and 0x80 != 0 })
    }

    @Test
    fun piecesComeTogetherAgain() {
        for (size in listOf(1399, 1400, 1401, 2797, 2798, 2799, 100_000)) {
            val picture = idr(size)
            val depacketizer = VideoDepacketizer()
            val frame = packets(sps, pps, picture).flatMap { depacketizer.push(it) }.single()
            assertEquals(listOf(sps, pps, picture).map { it.toList() }, frame.nals.map { it.toList() }, "$size bytes")
        }
    }

    /** The RTP packets of one picture, without the framing of the RTSP connection, which is checked on the way. */
    private fun packets(vararg nals: ByteArray): List<ByteArray> {
        val out = RtpPacketizer(96, 90_000, 1, 0).h264(0, nals.toList(), 1_000_000)
        val packets = ArrayList<ByteArray>()
        var at = 0
        while (at < out.size) {
            assertEquals('$'.code.toByte(), out[at])
            val length = out.u16(at + 2)
            packets += out.copyOfRange(at + 4, at + 4 + length)
            at += 4 + length
        }
        assertEquals(out.size, at)
        return packets
    }
}
