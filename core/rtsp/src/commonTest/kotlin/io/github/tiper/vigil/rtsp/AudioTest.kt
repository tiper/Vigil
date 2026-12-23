package io.github.tiper.vigil.rtsp

import io.github.tiper.vigil.video.AudioFormat
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AudioTest {
    @Test
    fun readsAacFromTheDescription() {
        val track = AudioTrack.fromSdp(
            "v=0\r\nm=video 0 RTP/AVP 96\r\na=rtpmap:96 H264/90000\r\na=control:track1\r\n" +
                "m=audio 0 RTP/AVP 97\r\na=rtpmap:97 MPEG4-GENERIC/16000/1\r\n" +
                "a=fmtp:97 streamtype=5; profile-level-id=15; mode=AAC-hbr; config=1408; SizeLength=13; IndexLength=3; IndexDeltaLength=3\r\n" +
                "a=control:track2\r\n",
        )!!
        assertEquals("track2", track.control)
        assertEquals(AudioFormat.Aac(16000, 1, byteArrayOf(0x14, 0x08)), track.format)
    }

    @Test
    fun aacWithFieldsLongerThanItsHeadersIsLeftOut() {
        // Each bit of an AU header is read one at a time: 2 billion of them would hang the stream,
        // and a 32-bit size could read as negative.
        fun sdp(sizeLength: Int, indexLength: Int) = "m=audio 0 RTP/AVP 97\r\na=rtpmap:97 MPEG4-GENERIC/16000/1\r\n" +
            "a=fmtp:97 mode=AAC-hbr; config=1408; SizeLength=$sizeLength; IndexLength=$indexLength\r\n"
        assertEquals(AudioTrack.Encoding.Aac, AudioTrack.fromSdp(sdp(13, 3))?.encoding)
        assertEquals(AudioTrack.Encoding.Aac, AudioTrack.fromSdp(sdp(16, 0))?.encoding)
        assertNull(AudioTrack.fromSdp(sdp(13, 2_000_000_000)))
        assertNull(AudioTrack.fromSdp(sdp(32, 3)))
    }

    @Test
    fun soundWithNoChannelsOrTooManyIsLeftOut() {
        for (channels in listOf(0, 9, 100_000)) {
            assertNull(AudioTrack.fromSdp("m=audio 0 RTP/AVP 96\r\na=rtpmap:96 L16/16000/$channels\r\n"), "$channels channels")
            assertNull(AudioTrack.fromSdp("m=audio 0 RTP/AVP 111\r\na=rtpmap:111 opus/48000/$channels\r\n"), "$channels channels")
        }
        assertEquals(AudioFormat.Pcm16(16000, 8), AudioTrack.fromSdp("m=audio 0 RTP/AVP 96\r\na=rtpmap:96 L16/16000/8\r\n")?.format)
    }

    @Test
    fun staticPayloadTypesNeedNoRtpmap() {
        assertEquals(AudioTrack.Encoding.Pcma, AudioTrack.fromSdp("m=audio 0 RTP/AVP 8\r\na=control:a\r\n")?.encoding)
        assertNull(AudioTrack.fromSdp("m=audio 0 RTP/AVP 97\r\na=rtpmap:97 speex/8000\r\n"))
    }

    @Test
    fun readsOpusFromTheDescription() {
        val track = AudioTrack.fromSdp("m=audio 0 RTP/AVP 111\r\na=rtpmap:111 opus/48000/2\r\na=control:audio\r\n")!!
        assertEquals(AudioTrack.Encoding.Opus, track.encoding)
        assertEquals(AudioFormat.Opus(channels = 2), track.format)
        assertEquals(48000, track.format.sampleRate)
    }

    @Test
    fun anOpusPacketIsOneFrame() {
        val opus = AudioDepacketizer(AudioTrack(null, AudioTrack.Encoding.Opus, AudioFormat.Opus(2)))
        assertContentEquals(byteArrayOf(0x78, 0x01), opus.push(rtp(0x78, 0x01)).single().data)
        assertEquals(emptyList(), opus.push(rtp()))
    }

    @Test
    fun anOpusPacketSaysHowLongItIs() {
        assertEquals(960, AudioFormat.Opus(2).samples(byteArrayOf(0x78))) // CELT, 20 ms, one frame
        assertEquals(1920, AudioFormat.Opus(2).samples(byteArrayOf(0x79))) // two of them
        assertEquals(2880, AudioFormat.Opus(2).samples(byteArrayOf(0x7B, 0x03))) // three, as the second byte says
        assertEquals(2880, AudioFormat.Opus(2).samples(byteArrayOf(0x18))) // SILK, 60 ms
        assertEquals(480, AudioFormat.Opus(2).samples(byteArrayOf(0x60))) // Hybrid, 10 ms
    }

    @Test
    fun decodesG711() {
        val ulaw = AudioDepacketizer(AudioTrack(null, AudioTrack.Encoding.Pcmu, AudioFormat.Pcm16(8000, 1)))
        // μ-law 0xFF and 0x7F are ±0; 0x00 is the loudest negative sample.
        assertContentEquals(listOf<Short>(0, 0, -32124), ulaw.push(rtp(0xFF, 0x7F, 0x00)).single().samples())
        val alaw = AudioDepacketizer(AudioTrack(null, AudioTrack.Encoding.Pcma, AudioFormat.Pcm16(8000, 1)))
        assertContentEquals(listOf<Short>(8, -8, 32256), alaw.push(rtp(0xD5, 0x55, 0xAA)).single().samples())
    }

    @Test
    fun readsAPacketInTheMiddleOfABuffer() {
        val opus = AudioDepacketizer(AudioTrack(null, AudioTrack.Encoding.Opus, AudioFormat.Opus(2)))
        val packet = rtp(0x78, 0x01)
        assertContentEquals(byteArrayOf(0x78, 0x01), opus.push(ByteArray(7) + packet + ByteArray(7), 7, packet.size).single().data)
    }

    @Test
    fun splitsAacPackets() {
        val track = AudioTrack(
            null, AudioTrack.Encoding.Aac, AudioFormat.Aac(16000, 1, byteArrayOf(0x14, 0x08)), AudioTrack.AacPacking(13, 3, 3),
        )
        // Two AU headers (16 bits each): sizes 3 and 2.
        val payload = intArrayOf(0x00, 0x20, 0x00, 0x18, 0x00, 0x10, 1, 2, 3, 4, 5)
        val frames = AudioDepacketizer(track).push(rtp(*payload))
        assertEquals(listOf(listOf<Byte>(1, 2, 3), listOf<Byte>(4, 5)), frames.map { it.data.toList() })
    }

    private fun rtp(vararg payload: Int) = byteArrayOf(0x80.toByte(), 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 1) +
        ByteArray(payload.size) { payload[it].toByte() }

    private fun AudioFrame.samples() = List(data.size / 2) { ((data[it * 2 + 1].toInt() shl 8) or (data[it * 2].toInt() and 0xFF)).toShort() }
}
