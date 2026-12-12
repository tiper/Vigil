package io.github.tiper.vigil.data.rtsp

import io.github.tiper.vigil.data.repository.DefaultRtspProbeRepository
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.LumaFrame
import io.github.tiper.vigil.domain.model.RtspProbeResult
import io.github.tiper.vigil.domain.model.StreamTrial
import io.github.tiper.vigil.domain.service.KeyframeDecoder
import io.github.tiper.vigil.rtsp.RtspClient
import io.github.tiper.vigil.rtsp.RtspConnector
import io.github.tiper.vigil.rtsp.RtspException
import io.github.tiper.vigil.rtsp.RtspTransport
import io.github.tiper.vigil.video.VideoFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource

/** Trying a stream out, over RTSP to a camera that misbehaves in one way at a time. */
@OptIn(ExperimentalCoroutinesApi::class)
class StreamWatchTest {
    @Test
    fun measuresWhatComes() = runTest {
        val camera = FakeCamera(backgroundScope)
        val played = assertIs<StreamTrial.Played>(tryOut(camera))

        assertEquals(1280 to 720, played.width to played.height)
        assertEquals("H264", played.codec)
        assertEquals(10.0, played.framesPerSecond, absoluteTolerance = 0.5)
        assertEquals(1000.0, played.bytesPerSecond.toDouble(), absoluteTolerance = 50.0)
        assertTrue(played.isSteady)
        assertEquals(null, played.isDecodable)
        assertEquals(4.seconds, played.watched)
        assertEquals(listOf("DESCRIBE", "SETUP", "PLAY", "TEARDOWN"), camera.requests)
        assertEquals(0, camera.open, "the connection is closed")
    }

    @Test
    fun aStreamThatNeverSendsAPictureHasNone() = runTest {
        val camera = FakeCamera(backgroundScope, pictureEvery = null)
        assertEquals(StreamTrial.NoPicture, tryOut(camera))
        assertEquals(0, camera.open)
        assertTrue("TEARDOWN" in camera.requests)
    }

    @Test
    fun aStreamWhoseKeyframeNeverComesHasNoPicture() = runTest {
        val camera = FakeCamera(backgroundScope, keyframes = false)
        assertEquals(StreamTrial.NoPicture, tryOut(camera))
        assertEquals(10_000, currentTime)
    }

    @Test
    fun aCameraThatSaysNothingIsUnreachable() = runTest {
        val silent = RtspConnector { _, _, _, _ -> awaitCancellation() }
        assertEquals(StreamTrial.Unreachable, tryOut(silent))
        assertEquals(StreamTrial.Unreachable, tryOut(RtspConnector { _, _, _, _ -> throw RtspException("refused", RtspException.Reason.Refused) }))
    }

    @Test
    fun aSlowFirstPictureIsWaitedForAndTimed() = runTest {
        val played = assertIs<StreamTrial.Played>(tryOut(FakeCamera(backgroundScope, startsAfter = 6.seconds)))
        assertEquals(6.seconds, played.firstPicture)
        assertTrue(played.isSteady)
    }

    @Test
    fun picturesTooFarApartAreAStall() = runTest {
        val played = assertIs<StreamTrial.Played>(tryOut(FakeCamera(backgroundScope, pictureEvery = 1900.milliseconds)))
        assertFalse(played.isSteady)
    }

    @Test
    fun aStreamThatStopsIsNotSteady() = runTest {
        val camera = FakeCamera(backgroundScope, hangsUpAfter = 5)
        val played = assertIs<StreamTrial.Played>(tryOut(camera))
        assertFalse(played.isSteady)
        assertEquals(0, camera.open)
    }

    @Test
    fun refusalsAreToldApart() = runTest {
        assertEquals(StreamTrial.NotFound, tryOut(FakeCamera(backgroundScope, refusing = "DESCRIBE" to "404 Not Found")))
        assertEquals(StreamTrial.Unauthorized, tryOut(FakeCamera(backgroundScope, refusing = "DESCRIBE" to "401 Unauthorized")))
        assertEquals(StreamTrial.Refused, tryOut(FakeCamera(backgroundScope, refusing = "SETUP" to "453 Not Enough Bandwidth")))
        assertEquals(StreamTrial.Refused, tryOut(FakeCamera(backgroundScope, refusing = "DESCRIBE" to "503 Service Unavailable")))
    }

    @Test
    fun aUserTheCameraForbidsIsToldApartFromAWrongPassword() = runTest {
        // A user without the right to watch, or one locked out for now: typing the password again won't help.
        val camera = FakeCamera(backgroundScope, refusing = "DESCRIBE" to "403 Forbidden")
        assertEquals(StreamTrial.Forbidden, tryOut(camera))
        assertEquals(1, camera.requests.count { it == "DESCRIBE" })
    }

    @Test
    fun describingSaysWhenTheCameraForbidsOrIsFull() = runTest {
        suspend fun described(status: String) =
            DefaultRtspProbeRepository(FakeCamera(backgroundScope, refusing = "DESCRIBE" to status), Dispatchers.Unconfined, Decoder(null))
                .probe("rtsp://192.0.2.5/live", Credentials("admin", "secret"))
        assertEquals(RtspProbeResult.Forbidden, described("403 Forbidden"))
        assertEquals(RtspProbeResult.Busy, described("453 Not Enough Bandwidth"))
        assertEquals(RtspProbeResult.Busy, described("503 Service Unavailable"))
        assertEquals(RtspProbeResult.NotFound, described("404 Not Found"))
    }

    @Test
    fun aWrongPasswordIsSentOnce() = runTest {
        val camera = FakeCamera(backgroundScope, refusing = "DESCRIBE" to "401 Unauthorized")
        tryOut(camera)
        assertEquals(1, camera.signIns)
    }

    @Test
    fun videoVigilCannotPlayIsNamed() = runTest {
        assertEquals(StreamTrial.Unsupported("MP4V-ES"), tryOut(FakeCamera(backgroundScope, codec = "MP4V-ES")))
    }

    @Test
    fun saysWhetherThisDeviceDecodesIt() = runTest {
        suspend fun decodes(works: Boolean) = assertIs<StreamTrial.Played>(tryOut(FakeCamera(backgroundScope), Decoder(works))).isDecodable
        assertEquals(true, decodes(works = true))
        assertEquals(false, decodes(works = false))
    }

    private suspend fun TestScope.tryOut(connector: RtspConnector, decoder: KeyframeDecoder = Decoder(null)): StreamTrial? =
        RtspClient("rtsp://192.0.2.5/live", "admin", "secret", connector, timeout = 8.seconds, clock = testTimeSource).tryOut(decoder, testTimeSource)

    /** @param works whether it decodes what it's given; `null` for a platform with none. */
    private class Decoder(private val works: Boolean?) : KeyframeDecoder {
        override val isAvailable = works != null
        override suspend fun jpeg(keyframe: VideoFrame): ByteArray? = null
        override suspend fun luma(keyframe: VideoFrame): LumaFrame? = if (works == true) LumaFrame(1, 1, intArrayOf(0)) else null
    }

    /**
     * Streams a picture of 100 bytes [pictureEvery] so often.
     *
     * @param pictureEvery `null` to agree to play and send nothing.
     * @param keyframes whether any picture can be started from.
     * @param hangsUpAfter how many pictures it sends before closing the connection.
     * @param refusing a request it answers with an error.
     */
    private class FakeCamera(
        private val scope: CoroutineScope,
        private val pictureEvery: Duration? = 100.milliseconds,
        private val startsAfter: Duration = 0.seconds,
        private val keyframes: Boolean = true,
        private val hangsUpAfter: Int = Int.MAX_VALUE,
        private val refusing: Pair<String, String>? = null,
        private val codec: String = "H264",
    ) : RtspConnector {
        val requests = mutableListOf<String>()
        var open = 0
        var signIns = 0

        override suspend fun connect(host: String, port: Int, secure: Boolean, certificate: String?): RtspTransport {
            open++
            return Connection()
        }

        private inner class Connection : RtspTransport {
            private val incoming = Channel<ByteArray>(Channel.UNLIMITED)
            private var pending = ByteArray(0)
            private var closed = false

            override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (pending.isEmpty()) pending = incoming.receiveCatching().getOrNull() ?: return -1
                val count = minOf(length, pending.size)
                pending.copyInto(buffer, offset, 0, count)
                pending = pending.copyOfRange(count, pending.size)
                return count
            }

            override suspend fun write(bytes: ByteArray) {
                val text = bytes.decodeToString()
                val method = text.substringBefore(' ')
                val cseq = text.substringAfter("CSeq: ").substringBefore("\r\n")
                requests += method
                if ("Authorization:" in text) signIns++
                fun answer(status: String, headers: String = "", body: String = "") {
                    incoming.trySend("RTSP/1.0 $status\r\nCSeq: $cseq\r\n${headers}Content-Length: ${body.length}\r\n\r\n$body".encodeToByteArray())
                }
                if (method == refusing?.first) return answer(refusing.second, "WWW-Authenticate: Digest realm=\"cam\", nonce=\"abc\"\r\n")
                when (method) {
                    "DESCRIBE" -> answer("200 OK", "Content-Type: application/sdp\r\n", sdp())
                    "SETUP" -> answer("200 OK", "Transport: RTP/AVP/TCP;unicast;interleaved=0-1\r\nSession: 1\r\n")
                    "PLAY" -> {
                        answer("200 OK")
                        if (pictureEvery != null) scope.launch { stream(pictureEvery) }
                    }
                    else -> answer("200 OK")
                }
            }

            private suspend fun stream(every: Duration) {
                delay(startsAfter)
                var picture = 0
                while (!closed) {
                    if (picture == hangsUpAfter) return run { incoming.close() }
                    val nal = ByteArray(100) { 1 }.also { it[0] = if (keyframes && picture == 0) 0x65 else 0x41 }
                    val time = picture * 9000
                    val header = byteArrayOf(0x80.toByte(), 0xE0.toByte(), (picture shr 8).toByte(), picture.toByte()) +
                        byteArrayOf((time shr 24).toByte(), (time shr 16).toByte(), (time shr 8).toByte(), time.toByte(), 0, 0, 0, 1)
                    incoming.trySend(byteArrayOf('$'.code.toByte(), 0, 0, (header.size + nal.size).toByte()) + header + nal)
                    picture++
                    delay(every)
                }
            }

            override fun close() {
                if (!closed) open--
                closed = true
                incoming.close()
            }
        }

        private fun sdp() = listOf(
            "v=0", "s=Camera", "t=0 0", "m=video 0 RTP/AVP 96", "a=rtpmap:96 $codec/90000",
            // 1280 × 720.
            "a=fmtp:96 packetization-mode=1;sprop-parameter-sets=Z0LAH9kAUAW7ARAAAAMAEAAAAwFA8YMkgA==,aMuDyyA=",
            "a=control:track1",
        ).joinToString("\r\n", postfix = "\r\n")
    }
}
