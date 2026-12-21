package io.github.tiper.vigil.rtsp

import io.github.tiper.vigil.rtsp.RtpPackets.Companion.PPS
import io.github.tiper.vigil.rtsp.RtpPackets.Companion.SPS
import io.github.tiper.vigil.rtsp.RtpPackets.Companion.idr
import io.github.tiper.vigil.rtsp.RtpPackets.Companion.slice
import io.github.tiper.vigil.video.NalType
import io.github.tiper.vigil.video.nalType
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VideoDepacketizerTest {
    private val rtp = RtpPackets()

    @Test
    fun reassemblesFragmentedFramesAndAddsParameterSetsToKeyframes() {
        val depacketizer = VideoDepacketizer(parameterSets = listOf(SPS, PPS))
        val keyframe = idr(1000)
        val frames = (rtp.frame(90_000, listOf(keyframe)) + rtp.frame(93_000, listOf(slice(250))))
            .flatMap(depacketizer::push)

        assertEquals(2, frames.size)
        assertTrue(frames[0].isKeyframe)
        assertEquals(listOf(NalType.SPS, NalType.PPS, NalType.IDR), frames[0].nals.map { it.nalType })
        assertContentEquals(keyframe, frames[0].nals[2])
        assertEquals(0L, frames[0].timestamp)
        assertEquals(3000L, frames[1].timestamp)
        assertEquals(listOf(NalType.SLICE), frames[1].nals.map { it.nalType })
    }

    @Test
    fun learnsParameterSetsFromTheStreamAndWaitsForAKeyframe() {
        val depacketizer = VideoDepacketizer()
        assertTrue(rtp.frame(0, listOf(slice(50))).flatMap(depacketizer::push).isEmpty())
        val frames = depacketizer.push(rtp.stapA(3000, listOf(SPS, PPS, idr(40)), marker = true))
        assertEquals(listOf(NalType.SPS, NalType.PPS, NalType.IDR), frames.single().nals.map { it.nalType })
    }

    @Test
    fun keepsBothPictureParameterSetsOfAStream() {
        val second = byteArrayOf(0x68, 0x42, 1)
        val inBand = VideoDepacketizer().push(rtp.stapA(0, listOf(SPS, PPS, second, idr(40)), marker = true))
        assertEquals(listOf(SPS, PPS, second).map { it.toList() }, inBand.single().nals.dropLast(1).map { it.toList() })
        val described = VideoDepacketizer(parameterSets = listOf(SPS, PPS, second)).push(rtp.packet(3000, idr(40), marker = true))
        assertEquals(listOf(SPS, PPS, second).map { it.toList() }, described.single().nals.dropLast(1).map { it.toList() })
    }

    @Test
    fun dropsFramesAfterALostPacketUntilTheNextKeyframe() {
        val depacketizer = VideoDepacketizer(parameterSets = listOf(SPS, PPS))
        assertEquals(1, rtp.frame(0, listOf(idr(300))).flatMap(depacketizer::push).size)
        val damaged = rtp.frame(3000, listOf(slice(300)))
        assertTrue((listOf(damaged.first()) + damaged.drop(2)).flatMap(depacketizer::push).isEmpty())
        assertTrue(rtp.frame(6000, listOf(slice(30))).flatMap(depacketizer::push).isEmpty())
        assertEquals(1, rtp.frame(9000, listOf(idr(30))).flatMap(depacketizer::push).size)
    }

    @Test
    fun dropsAKeyframeThatLostAPacketOfItsOwn() {
        val depacketizer = VideoDepacketizer(parameterSets = listOf(SPS, PPS))
        // Cameras cut a big picture into several slices, each its own NAL unit. Losing a packet of
        // the first one leaves the rest arriving whole, and they look like a keyframe of their own:
        // a decoder given them draws the slices it has and leaves the rest of the picture green.
        val damaged = rtp.frame(0, listOf(idr(300), idr(300)))
        assertTrue((damaged.take(1) + damaged.drop(2)).flatMap(depacketizer::push).isEmpty())
        assertEquals(1, rtp.frame(3000, listOf(idr(300))).flatMap(depacketizer::push).size)
    }

    @Test
    fun readsAPacketInTheMiddleOfABuffer() {
        val depacketizer = VideoDepacketizer(parameterSets = listOf(SPS, PPS))
        val packet = rtp.packet(0, idr(50), marker = true)
        val frames = depacketizer.push(ByteArray(7) + packet + ByteArray(7), 7, packet.size)
        assertContentEquals(idr(50), frames.single().nals.last())
    }

    @Test
    fun aFrameWithoutAMarkerEndsWhenTheNextStarts() {
        val depacketizer = VideoDepacketizer(parameterSets = listOf(SPS, PPS))
        assertTrue(depacketizer.push(rtp.packet(0, idr(50), marker = false)).isEmpty())
        // The next frame is a single packet: both end with it.
        val frames = depacketizer.push(rtp.packet(3000, slice(20), marker = true))
        assertEquals(listOf(0L, 3000L), frames.map { it.timestamp })
        assertEquals(listOf(NalType.SPS, NalType.PPS, NalType.IDR), frames[0].nals.map { it.nalType })
        assertEquals(listOf(NalType.SLICE), frames[1].nals.map { it.nalType })
        // A packet that ends nothing.
        assertTrue(depacketizer.push(rtp.packet(6000, slice(20), marker = false)).isEmpty())
    }

    @Test
    fun dropsAPictureTooLargeToHold() {
        // A camera that never ends a picture would otherwise fill the memory with it.
        val depacketizer = VideoDepacketizer(parameterSets = listOf(SPS, PPS))
        assertTrue(rtp.frame(0, listOf(idr(9 * 1024 * 1024)), maxPayload = 60_000).flatMap(depacketizer::push).isEmpty())
        assertTrue(rtp.frame(3000, listOf(slice(30))).flatMap(depacketizer::push).isEmpty())
        assertEquals(1, rtp.frame(6000, listOf(idr(30))).flatMap(depacketizer::push).size)
    }

    @Test
    fun countsTheHeaderOfAUnitRebuiltFromFragments() {
        val depacketizer = VideoDepacketizer(parameterSets = listOf(SPS, PPS))
        assertEquals(1, rtp.frame(0, listOf(idr(8 * 1024 * 1024)), maxPayload = 60_000).flatMap(depacketizer::push).size)
        assertTrue(rtp.frame(3000, listOf(idr(8 * 1024 * 1024 + 1)), maxPayload = 60_000).flatMap(depacketizer::push).isEmpty())
    }

    @Test
    fun dropsAPictureOfTooManyPieces() {
        // Tiny units cost few bytes, but each still takes room to keep.
        val depacketizer = VideoDepacketizer(parameterSets = listOf(SPS, PPS))
        assertTrue(depacketizer.push(rtp.stapA(0, List(20_000) { byteArrayOf(0x06) } + listOf(idr(30)), marker = true)).isEmpty())
        assertEquals(1, rtp.frame(3000, listOf(idr(30))).flatMap(depacketizer::push).size)
    }

    @Test
    fun skipsEmptyUnitsInAnAggregate() {
        val frames = VideoDepacketizer(parameterSets = listOf(SPS, PPS)).push(rtp.stapA(0, listOf(ByteArray(0), idr(30)), marker = true))
        assertEquals(listOf(NalType.SPS, NalType.PPS, NalType.IDR), frames.single().nals.map { it.nalType })
    }

    @Test
    fun unwrapsTimestamps() {
        val depacketizer = VideoDepacketizer(parameterSets = listOf(SPS, PPS))
        val frames = (rtp.frame(0xFFFFF000L, listOf(idr(10))) + rtp.frame(0x00000BB8L, listOf(slice(10))))
            .flatMap(depacketizer::push)
        assertEquals(0x1000L + 0xBB8L, frames[1].timestamp - frames[0].timestamp)
    }
}
