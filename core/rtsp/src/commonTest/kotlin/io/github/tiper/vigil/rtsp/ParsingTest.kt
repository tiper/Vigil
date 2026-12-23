package io.github.tiper.vigil.rtsp

import io.github.tiper.vigil.video.NalType
import io.github.tiper.vigil.video.SpsInfo
import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.nalType
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class ParsingTest {
    @Test
    fun readsPictureSizeFromSps() {
        val baseline = Base64.decode("Z0LAH9kAUAW7ARAAAAMAEAAAAwFA8YMkgA==")
        assertEquals(1280 to 720, SpsInfo.parse(baseline).let { it.width to it.height })
        assertEquals("avc1.42c01f", SpsInfo.codecString(baseline))
        // High profile, 1088 lines cropped to 1080.
        val high = SpsInfo.parse(Base64.decode("Z2QAKKzZQHgCJ+XARAAAAwAEAAADAMg8YMZY"))
        assertEquals(1920 to 1080, high.width to high.height)
    }

    @Test
    fun parsesUrls() {
        val url = RtspUrl.parse("rtsp://ad%40min:p%3Ass@192.168.1.10:8554/Streaming/Channels/101?transport=tcp")
        assertEquals("192.168.1.10", url.host)
        assertEquals(8554, url.port)
        assertEquals("ad@min", url.username)
        assertEquals("p:ss", url.password)
        assertEquals("rtsp://192.168.1.10:8554/Streaming/Channels/101?transport=tcp", url.toString())

        val plain = RtspUrl.parse("rtsp://camera.local")
        assertEquals(554, plain.port)
        assertNull(plain.username)
        assertEquals("rtsp://camera.local/", plain.toString())
        assertEquals("fe80::1", RtspUrl.parse("rtsp://[fe80::1]:10554/live").host)
    }

    @Test
    fun anAddressGoesOnFromAnotherOnlyOnTheSameServer() {
        val base = RtspUrl.parse("rtsp://cam.local/live?pwd=x")
        assertEquals("/track1", RtspUrl.parse("rtsp://admin:x@CAM.local:554/live?pwd=x/track1").pathAfter(base))
        assertEquals("", RtspUrl.parse("rtsp://cam.local/live?pwd=x").pathAfter(base))
        assertNull(RtspUrl.parse("rtsp://cam.local/live/track1").pathAfter(base))
        assertNull(RtspUrl.parse("rtsp://cam.local/live?pwd=xy").pathAfter(base))
        assertEquals("track1", RtspUrl.parse("rtsp://cam.local/live/track1").pathAfter(RtspUrl.parse("rtsp://cam.local/live/")))
        assertNull(RtspUrl.parse("rtsp://cam.local:8554/live?pwd=x").pathAfter(base))
        assertNull(RtspUrl.parse("rtsps://cam.local/live?pwd=x").pathAfter(base))
        assertNull(RtspUrl.parse("rtsp://198.51.100.7/live?pwd=x").pathAfter(base))
    }

    @Test
    fun refusesAddressesThatWouldSplitARequest() {
        assertFailsWith<IllegalArgumentException> { RtspUrl.parse("rtsp://192.0.2.10/live RTSP/1.0\r\nCSeq: 1\r\n\r\nGET /") }
        assertFailsWith<IllegalArgumentException> { RtspUrl.parse("rtsp://192.0.2.10/live\n") }
    }

    @Test
    fun findsTheH264TrackInSdp() {
        val sdp = listOf(
            "v=0", "o=- 0 0 IN IP4 127.0.0.1", "s=Camera", "t=0 0", "a=control:*",
            "m=audio 0 RTP/AVP 0", "a=control:audio",
            "m=video 0 RTP/AVP 96", "a=rtpmap:96 H264/90000",
            "a=fmtp:96 packetization-mode=1;profile-level-id=42c01f;sprop-parameter-sets=Z0LAH9kAUAW7ARAAAAMAEAAAAwFA8YMkgA==,aMuDyyA=",
            "a=control:track1",
        ).joinToString("\r\n")
        val track = VideoTrack.fromSdp(sdp)!!
        assertEquals("track1", track.control)
        assertEquals(VideoCodec.H264, track.codec)
        assertEquals(listOf(NalType.SPS, NalType.PPS), track.parameterSets.map { it.nalType })
        assertNull(VideoTrack.fromSdp(sdp.replace("H264", "VP8")))
    }

    @Test
    fun namesTheVideoCodec() {
        assertEquals("H265", videoCodec("v=0\r\nm=audio 0 RTP/AVP 0\r\nm=video 0 RTP/AVP 97\r\na=rtpmap:97 H265/90000\r\n"))
        assertEquals("JPEG", videoCodec("m=video 0 RTP/AVP 26\r\n"))
        assertEquals(null, videoCodec("m=audio 0 RTP/AVP 0\r\n"))
    }

    @Test
    fun aPayloadTypeThatIsNotANumberNamesNoCodec() {
        // Taken as a pattern, "9." would match the 96 below, and "(" would not compile.
        assertNull(videoCodec("m=video 0 RTP/AVP 9.\r\na=rtpmap:96 H265/90000\r\n"))
        assertNull(videoCodec("m=video 0 RTP/AVP (\r\na=rtpmap:96 H265/90000\r\n"))
    }
}
