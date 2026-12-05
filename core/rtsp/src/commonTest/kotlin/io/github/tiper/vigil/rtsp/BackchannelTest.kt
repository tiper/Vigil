package io.github.tiper.vigil.rtsp

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BackchannelTest {
    private val video = "m=video 0 RTP/AVP 96\r\na=control:track1\r\na=sendonly\r\n"
    private val microphone = "m=audio 0 RTP/AVP 0\r\na=control:track2\r\na=sendonly\r\n"

    @Test
    fun takesTheTrackTheOptionAdded() {
        val speaker = "m=audio 0 RTP/AVP 97 8\r\na=control:speaker\r\na=rtpmap:97 opus/48000/2\r\na=rtpmap:8 PCMA/8000\r\na=sendonly\r\n"
        val track = assertNotNull(BackchannelTrack.fromSdp(video + microphone + speaker, video + microphone))
        assertEquals("speaker", track.control)
        assertEquals(8, track.payloadType)
        assertEquals(BackchannelTrack.Encoding.Pcma, track.encoding)
    }

    @Test
    fun aCameraThatMarksItsOwnSoundSendonlyHasNoSpeaker() {
        assertNull(BackchannelTrack.fromSdp(video + microphone, video + microphone))
    }

    @Test
    fun skipsSoundItCantSend() {
        val speaker = "m=audio 0 RTP/AVP 97\r\na=control:speaker\r\na=rtpmap:97 PCMU/16000\r\na=sendonly\r\n"
        assertNull(BackchannelTrack.fromSdp(video + speaker, video))
    }

    @Test
    fun g711SurvivesTheWayBack() {
        val track = { encoding: String, payload: Int -> "m=audio 0 RTP/AVP $payload\r\na=rtpmap:$payload $encoding/8000\r\n" }
        val ulaw = AudioDepacketizer(assertNotNull(AudioTrack.fromSdp(track("PCMU", 0))))
        val alaw = AudioDepacketizer(assertNotNull(AudioTrack.fromSdp(track("PCMA", 8))))
        for (sample in listOf(0, 1, -1, 100, -100, 1000, -1000, 8000, -8000, 30000, -30000, 32767, -32768)) {
            assertClose(sample, back(ulaw, ulaw(sample)))
            assertClose(sample, back(alaw, alaw(sample)))
        }
    }

    @Test
    fun cutsSoundIntoRtpPackets() {
        val track = BackchannelTrack("speaker", 8, BackchannelTrack.Encoding.Pcma)
        val packets = backchannelPackets(ByteArray(2 * 200), track, channel = 4, ssrc = 0x01020304)
        assertEquals(listOf(4 + 12 + 160, 4 + 12 + 40), packets.map { it.size })
        val second = packets[1]
        assertEquals('$'.code.toByte(), second[0])
        assertEquals(4, second[1].toInt())
        assertEquals(52, second[3].toInt())
        assertEquals(0x80.toByte(), second[4])
        assertEquals(8, second[5].toInt())
        assertEquals(1, second[7].toInt())
        assertEquals(160, (second[10].toInt() and 0xFF shl 8) or (second[11].toInt() and 0xFF))
        assertEquals(listOf<Byte>(1, 2, 3, 4), second.slice(12..15))
    }

    private fun back(depacketizer: AudioDepacketizer, byte: Byte): Int {
        val rtp = byteArrayOf(0x80.toByte(), 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 2, byte)
        val pcm = depacketizer.push(rtp).single().data
        return (pcm[0].toInt() and 0xFF) or (pcm[1].toInt() shl 8)
    }

    private fun assertClose(sample: Int, decoded: Int) {
        val allowed = maxOf(abs(sample) / 16, 16)
        assertTrue(abs(sample - decoded) <= allowed, "$sample came back as $decoded")
    }
}
