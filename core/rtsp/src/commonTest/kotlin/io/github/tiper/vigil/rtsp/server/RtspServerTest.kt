package io.github.tiper.vigil.rtsp.server

import io.github.tiper.vigil.rtsp.AudioFrame
import io.github.tiper.vigil.rtsp.MediaTracks
import io.github.tiper.vigil.rtsp.RtpPackets.Companion.idr
import io.github.tiper.vigil.rtsp.RtpPackets.Companion.slice
import io.github.tiper.vigil.rtsp.RtspClient
import io.github.tiper.vigil.rtsp.RtspException
import io.github.tiper.vigil.rtsp.RtspMessage
import io.github.tiper.vigil.rtsp.RtspProbe
import io.github.tiper.vigil.rtsp.RtspReader
import io.github.tiper.vigil.rtsp.RtspMedia
import io.github.tiper.vigil.rtsp.RtspTransport
import io.github.tiper.vigil.rtsp.VideoMedia
import io.github.tiper.vigil.rtsp.pictures
import io.github.tiper.vigil.rtsp.u32
import io.github.tiper.vigil.video.AudioFormat
import io.github.tiper.vigil.video.VideoFrame
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource
import kotlinx.coroutines.withTimeoutOrNull

class RtspServerTest {
    private val sps = Base64.decode("Z0LAH9kAUAW7ARAAAAMAEAAAAwFA8YMkgA==")
    private val pps = Base64.decode("aMuDyyA=")
    private var keyframesWanted = 0
    /** The running test's clock, which `delay` moves; [connect] sets it. */
    private var now: TimeSource = TimeSource.Monotonic
    private val server = RtspServer(
        "vigil",
        "secret",
        "/camera",
        nonce = { "n${nonces++}" },
        onKeyframeWanted = { keyframesWanted++ },
        clock = object : TimeSource {
            override fun markNow() = now.markNow()
        },
    ).apply { parameterSets(sps, pps) }
    private var nonces = 0

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun TestScope.connect(gate: CompletableDeferred<Unit>? = null, pace: Duration = Duration.ZERO): RtspTransport {
        now = testTimeSource
        val pipe = Pipe(gate, pace)
        backgroundScope.launch { server.serve(pipe.server) }
        return pipe.client
    }

    private fun TestScope.viewer(address: String = "rtsp://vigil:secret@phone.local:8554/camera", gate: CompletableDeferred<Unit>? = null): RtspClient {
        val transport = connect(gate)
        return RtspClient(address, connector = { _, _, _, _ -> transport })
    }

    /** Hands in [frames] once [count] viewers are watching. */
    private fun CoroutineScope.encode(count: Int = 1, frames: RtspServer.() -> Unit) = launch {
        server.viewers.first { it == count }
        server.frames()
    }

    @Test
    fun vigilPlaysTheStream() = runTest {
        backgroundScope.encode {
            videoFrame(listOf(idr(300)), START, keyframe = true)
            videoFrame(listOf(slice(40)), START + 100_000, keyframe = false)
            videoFrame(listOf(slice(50)), START + 200_000, keyframe = false)
        }
        val frames = viewer().pictures().take(3).toList()

        assertEquals(listOf(true, false, false), frames.map { it.isKeyframe })
        assertEquals(listOf(0L, 9000L, 18000L), frames.map { it.timestamp - frames.first().timestamp })
        assertEquals(listOf(sps.toList(), pps.toList(), idr(300).toList()), frames.first().nals.map { it.toList() })
        assertEquals(1, keyframesWanted)
    }

    @Test
    fun aPictureTooBigForOnePacketArrivesWhole() = runTest {
        val big = idr(100_000)
        backgroundScope.encode { videoFrame(listOf(big), START, keyframe = true) }
        // The client shows a picture once the next one starts.
        backgroundScope.encode { videoFrame(listOf(slice(10)), START + 1, keyframe = false) }
        val frame = viewer().pictures().first()
        assertContentEquals(big, frame.nals.last())
    }

    @Test
    fun aViewerStartsAtAKeyframe() = runTest {
        backgroundScope.encode {
            videoFrame(listOf(slice(40)), START, keyframe = false)
            videoFrame(listOf(slice(41)), START + 100_000, keyframe = false)
            videoFrame(listOf(idr(300)), START + 200_000, keyframe = true)
            videoFrame(listOf(slice(42)), START + 300_000, keyframe = false)
        }
        val frames = viewer().pictures().take(2).toList()
        assertEquals(listOf(true, false), frames.map { it.isKeyframe })
        assertEquals(42, frames.last().nals.single().size)
    }

    @Test
    fun onlySignedInViewersWantTheCamera() = runTest {
        viewer("rtsp://vigil:guess@phone.local:8554/camera").probe()
        assertEquals(0, server.wanted.value)

        val watching = backgroundScope.launch { viewer().pictures().collect {} }
        server.wanted.first { it == 1 }
        watching.cancel()
        server.wanted.first { it == 0 }
    }

    @Test
    fun aViewerThereIsNoRoomForIsToldSoOnceItSignsIn() = runTest {
        var asked = false
        fun client(password: String) = RtspClient("rtsp://vigil:$password@phone.local:8554/camera", connector = { _, _, _, _ ->
            Pipe(gate = null).also { pipe ->
                backgroundScope.launch { server.serve(pipe.server) { asked = true; false } }
            }.client
        })
        client(password = "guess").probe()
        assertFalse(asked)

        assertEquals(RtspException.Reason.Busy, assertFailsWith<RtspException> { client(password = "secret").pictures().first() }.reason)
        assertTrue(asked)
        assertEquals(0, server.wanted.value)
    }

    @Test
    fun viewersReadAndChangeParametersUntilTheLastOneLeaves() = runTest {
        val light = RtspParameter("light", setOf("on", "off"), "off", whenAlone = "off")
        val lens = RtspParameter("lens", setOf("back", "front"), "back")
        val phone = RtspServer("vigil", "secret", "/camera", nonce = { "n0" }, parameters = listOf(light, lens)).apply { parameterSets(sps, pps) }
        fun TestScope.asker(password: String = "secret"): RtspClient {
            val pipe = Pipe(null)
            backgroundScope.launch { phone.serve(pipe.server) }
            return RtspClient("rtsp://vigil:$password@phone.local:8554/camera", connector = { _, _, _, _ -> pipe.client })
        }
        // Someone watching, as whoever changes them is.
        val pipe = Pipe(null)
        backgroundScope.launch { phone.serve(pipe.server) }
        RawClient(pipe.client, RtspReader(pipe.client, 10.seconds)).request("DESCRIBE", "/camera")

        assertEquals(mapOf("light" to "off", "lens" to "back"), asker().parameters("light", "lens"))
        assertFailsWith<RtspException> { asker("guess").setParameter("light", "on") }
        assertFailsWith<RtspException> { asker().setParameter("light", "dim") }
        assertFailsWith<RtspException> { asker().setParameter("zoom", "2") }
        assertEquals("off", light.value.value)

        asker().setParameter("light", "on")
        asker().setParameter("lens", "front")
        assertEquals(mapOf("light" to "on", "lens" to "front"), asker().parameters("light", "lens"))
        // The device changes them too.
        lens.value.value = "back"
        light.offered.value = false
        assertEquals(mapOf("lens" to "back"), asker().parameters("lens"))
        // Asked about both, it answers what it has: a front lens has no light.
        assertEquals(mapOf("lens" to "back"), asker().parameters("light", "lens"))
        assertEquals(emptyMap(), asker().parameters("light"))
        assertFailsWith<RtspException> { asker().setParameter("light", "on") }
        light.offered.value = true

        // With nobody left, the light goes off; the lens stays as it is.
        lens.value.value = "front"
        testScheduler.runCurrent()
        pipe.client.close()
        phone.wanted.first { it == 0 }
        assertEquals("off", light.value.value)
        assertEquals("front", lens.value.value)
    }

    @Test
    fun whatALensOffersIsKnownByTheTimeTheViewerHearsBack() = runTest {
        val light = RtspParameter("light", setOf("on", "off"), "off")
        val lens = RtspParameter("lens", setOf("back", "front"), "back", onSet = { light.offered.value = it == "back" })
        val phone = RtspServer("vigil", "secret", "/camera", nonce = { "n0" }, parameters = listOf(light, lens)).apply { parameterSets(sps, pps) }
        fun TestScope.asker(): RtspClient {
            val pipe = Pipe(null)
            backgroundScope.launch { phone.serve(pipe.server) }
            return RtspClient("rtsp://vigil:secret@phone.local:8554/camera", connector = { _, _, _, _ -> pipe.client })
        }

        // A viewer asks again as soon as the lens changes, and the light's there on the back one.
        asker().setParameter("lens", "front")
        assertEquals(mapOf("lens" to "front"), asker().parameters("light", "lens"))
        asker().setParameter("lens", "back")
        assertEquals(mapOf("light" to "off", "lens" to "back"), asker().parameters("light", "lens"))
    }

    @Test
    fun aCameraWithoutParametersSaysSo() = runTest {
        assertEquals(emptyMap(), viewer().parameters("light"))
        assertFailsWith<RtspException> { viewer().setParameter("light", "on") }
    }

    @Test
    fun anotherPictureMakesViewersStartAgain() = runTest {
        backgroundScope.encode { videoFrame(listOf(idr(300)), START, keyframe = true) }
        val frames = viewer().pictures()
        val watching = backgroundScope.async { runCatching { frames.toList() } }
        server.viewers.first { it == 1 }
        // The same again changes nothing.
        server.parameterSets(sps, pps)
        testScheduler.runCurrent()
        assertEquals(1, server.viewers.first())

        server.parameterSets(sps.copyOf().also { it[it.size - 1] = 0x7F }, pps)
        assertTrue(watching.await().isFailure)
        server.viewers.first { it == 0 }
    }

    @Test
    fun viewersTalkThroughTheSpeaker() = runTest {
        val heard = mutableListOf<Short>()
        val phone = RtspServer("vigil", "secret", "/camera", nonce = { "n${nonces++}" }, speaker = { heard += it.toList() }).apply { parameterSets(sps, pps) }
        fun TestScope.talker(): RtspClient {
            val pipe = Pipe(null)
            backgroundScope.launch { phone.serve(pipe.server) }
            return RtspClient("rtsp://vigil:secret@phone.local:8554/camera", connector = { _, _, _, _ -> pipe.client })
        }
        assertTrue(talker().hasBackchannel())
        // A second of a rising tone, 8 kHz 16-bit little-endian.
        val samples = ShortArray(8_000) { (it * 4 - 16_000).toShort() }
        val pcm = ByteArray(samples.size * 2) { i -> (samples[i / 2].toInt() shr (8 * (i % 2))).toByte() }
        talker().talk(pcm)
        testScheduler.runCurrent()

        assertEquals(samples.size, heard.size)
        // G.711 keeps a sample to within a few percent of itself.
        samples.zip(heard).forEach { (said, played) -> assertTrue(kotlin.math.abs(said - played) <= 64 + kotlin.math.abs(said.toInt()) / 16, "$said -> $played") }
    }

    @Test
    fun aDeviceWithoutASpeakerHasNoBackChannel() = runTest {
        assertFalse(viewer().hasBackchannel())
    }

    @Test
    fun aViewerComingBackSignsInAgainAtOnce() = runTest {
        // One client for every connection, as a camera feed keeps: it opens with the last sign-in,
        // which a new connection's nonce doesn't take.
        val client = RtspClient("rtsp://vigil:secret@phone.local:8554/camera", connector = { _, _, _, _ -> connect() })
        repeat(2) {
            backgroundScope.encode { videoFrame(listOf(idr(300)), START, keyframe = true) }
            client.pictures().first()
            testScheduler.runCurrent()
            server.viewers.first { it == 0 }
        }
        // Not refused, so not kept waiting as a guesser is.
        assertEquals(0, currentTime)
    }

    @Test
    fun theWrongPasswordIsRefused() = runTest {
        val error = assertFailsWith<RtspException> { viewer("rtsp://vigil:guess@phone.local:8554/camera").pictures().toList() }
        assertEquals(RtspException.Reason.Unauthorized, error.reason)
        assertEquals(RtspProbe.Unauthorized, viewer("rtsp://phone.local:8554/camera").probe())
        assertEquals(RtspProbe.Unauthorized, viewer("rtsp://admin:secret@phone.local:8554/camera").probe())
        assertEquals(0, server.viewers.first())
    }

    @Test
    fun guessingEndsTheConnection() = runTest {
        val transport = connect()
        val reader = RtspReader(transport, 10.seconds)
        repeat(3) {
            transport.write("DESCRIBE rtsp://phone.local:8554/camera RTSP/1.0\r\nCSeq: $it\r\nAuthorization: Digest username=\"vigil\", nonce=\"n0\", uri=\"x\", response=\"0\"\r\n\r\n".encodeToByteArray())
            assertEquals(401, (reader.next() as RtspMessage.Response).status)
        }
        assertFailsWith<RtspException> { reader.next() }
    }

    @Test
    fun aProbeSeesThePictureSize() = runTest {
        assertEquals(RtspProbe.Video("H264", 1280, 720), viewer().probe())
        assertEquals(RtspProbe.NotFound(404), viewer("rtsp://vigil:secret@phone.local:8554/other").probe())
    }

    @Test
    fun soundComesWithThePicture() = runTest {
        val format = AudioFormat.Aac(16_000, 1, byteArrayOf(0x14, 0x08))
        server.sound(format)
        val aac = ByteArray(300) { it.toByte() }
        backgroundScope.encode {
            videoFrame(listOf(idr(300)), START, keyframe = true)
            soundFrame(aac, START + 10_000)
            videoFrame(listOf(slice(40)), START + 100_000, keyframe = false)
        }
        val media = viewer().media().take(3).toList()

        assertEquals(format, (media[0] as MediaTracks).audio)
        assertTrue(media[1] is VideoMedia || media[1] is AudioFrame)
        val sound = media.filterIsInstance<AudioFrame>().single()
        assertEquals(format, sound.format)
        assertContentEquals(aac, sound.data)
    }

    @Test
    fun withoutSoundTheStreamHasNone() = runTest {
        backgroundScope.encode { videoFrame(listOf(idr(300)), START, keyframe = true) }
        assertEquals(null, (viewer().media().first() as MediaTracks).audio)
    }

    @Test
    fun aViewerThatCannotKeepUpLosesPicturesNotTheOthers() = runTest {
        val gate = CompletableDeferred<Unit>()
        val slow = viewer(gate = gate)
        val frames = ArrayList<VideoFrame>()
        val watching = backgroundScope.launch { slow.pictures().collect { frames += it } }
        server.viewers.first { it == 1 }
        server.videoFrame(listOf(idr(300)), START, keyframe = true)
        repeat(500) { server.videoFrame(listOf(slice(40)), START + (it + 1) * FRAME, keyframe = false) }
        server.videoFrame(listOf(idr(301)), START + 501 * FRAME, keyframe = true)
        gate.complete(Unit)
        testScheduler.runCurrent()
        // Room again: it carries on from the next keyframe.
        server.videoFrame(listOf(idr(302)), START + 502 * FRAME, keyframe = true)
        server.videoFrame(listOf(slice(41)), START + 503 * FRAME, keyframe = false)
        server.videoFrame(listOf(slice(42)), START + 504 * FRAME, keyframe = false)
        testScheduler.runCurrent()
        watching.cancel()

        assertTrue(frames.size < 100, "${frames.size} pictures")
        assertEquals(listOf(302, 41, 42), frames.takeLast(3).map { it.nals.last().size })
        assertTrue(frames[frames.size - 3].isKeyframe)
    }

    @Test
    fun soundDoesNotCrowdOutThePictures() = runTest {
        server.sound(AudioFormat.Aac(44_100, 1, byteArrayOf(0x12, 0x08)))
        val gate = CompletableDeferred<Unit>()
        val slow = viewer(gate = gate)
        val media = ArrayList<RtspMedia>()
        val watching = backgroundScope.launch { slow.media().collect { media += it } }
        server.viewers.first { it == 1 }
        // Three seconds the viewer takes in nothing, with as much sound as AAC has in that time.
        server.videoFrame(listOf(idr(300)), START, keyframe = true)
        repeat(45) { picture ->
            repeat(3) { server.soundFrame(ByteArray(200), START + picture * FRAME + it * 22_000) }
            server.videoFrame(listOf(slice(40)), START + (picture + 1) * FRAME, keyframe = false)
        }
        gate.complete(Unit)
        testScheduler.runCurrent()
        watching.cancel()

        assertEquals(46, media.count { it is VideoMedia })
        assertEquals(135, media.count { it is AudioFrame })
    }

    @Test
    fun aViewerThatTakesNothingInIsLetGoAndTheOthersWatchOn() = runTest {
        // One that set up and stopped reading: what's sent to it piles up.
        val stuck = connect(gate = CompletableDeferred())
        val raw = RawClient(stuck, RtspReader(stuck, 10.minutes))
        raw.request("SETUP", "/camera/video", "Transport: RTP/AVP/TCP;unicast;interleaved=0-1")
        raw.request("PLAY", "/camera")
        val frames = ArrayList<VideoFrame>()
        backgroundScope.launch { viewer().pictures().collect { frames += it } }
        server.viewers.first { it == 2 }
        backgroundScope.launch {
            server.videoFrame(listOf(idr(300)), START, keyframe = true)
            var at = START
            while (true) {
                delay(1.seconds)
                at += 1_000_000
                server.videoFrame(listOf(slice(40)), at, keyframe = false)
            }
        }

        // Given the time a phone on a weak network may need, and not much more.
        assertEquals(null, withTimeoutOrNull(14.seconds) { server.viewers.first { it == 1 } })
        assertEquals(1, withTimeoutOrNull(2.seconds) { server.viewers.first { it == 1 } })
        val seen = frames.size
        delay(5.seconds)
        assertTrue(seen >= 14, "$seen pictures")
        assertTrue(frames.size > seen)
        assertEquals(1, server.viewers.first())
    }

    @Test
    fun aViewerIsGivenTheWholeTimeFromWhenAWriteBegins() = runTest {
        val stuck = connect(gate = CompletableDeferred())
        val raw = RawClient(stuck, RtspReader(stuck, 10.minutes))
        raw.request("SETUP", "/camera/video", "Transport: RTP/AVP/TCP;unicast;interleaved=0-1")
        raw.request("PLAY", "/camera")
        server.viewers.first { it == 1 }
        // Quiet for a while first: the time counts from the picture, not from the connection.
        delay(10.seconds)
        server.videoFrame(listOf(idr(300)), START, keyframe = true)

        assertEquals(null, withTimeoutOrNull(14.9.seconds) { server.viewers.first { it == 0 } })
        assertEquals(0, withTimeoutOrNull(0.2.seconds) { server.viewers.first { it == 0 } })
    }

    @Test
    fun aViewerSlowToTakeEachPictureInStaysOn() = runTest {
        // Ten seconds for each: slow, but every write ends well inside the time.
        val slow = connect(pace = 10.seconds)
        val raw = RawClient(slow, RtspReader(slow, 10.minutes))
        raw.request("SETUP", "/camera/video", "Transport: RTP/AVP/TCP;unicast;interleaved=0-1")
        raw.request("PLAY", "/camera")
        server.viewers.first { it == 1 }
        server.videoFrame(listOf(idr(300)), START, keyframe = true)
        repeat(5) { server.videoFrame(listOf(slice(40)), START + (it + 1) * FRAME, keyframe = false) }

        // Eight writes in, more than enough to add up to the time, short of the viewer's own silence.
        delay(80.seconds)
        assertEquals(1, server.viewers.first())
    }

    @Test
    fun aViewerPausesAndPlaysAgain() = runTest {
        val transport = connect()
        val reader = RtspReader(transport, 10.seconds)
        val client = RawClient(transport, reader)
        client.request("SETUP", "/camera/video", "Transport: RTP/AVP/TCP;unicast;interleaved=0-1")
        client.request("PLAY", "/camera")
        server.videoFrame(listOf(idr(20)), START, keyframe = true)
        assertEquals(20, reader.nextPicture())

        assertEquals(200, client.request("PAUSE", "/camera").status)
        assertEquals(0, server.viewers.first())
        // Nothing comes while paused: the next thing it hears is the answer to PLAY.
        server.videoFrame(listOf(idr(21)), START + FRAME, keyframe = true)
        assertEquals(200, client.request("PLAY", "/camera").status)
        assertEquals(1, server.viewers.first())
        assertEquals(2, keyframesWanted)
        server.videoFrame(listOf(idr(22)), START + 2 * FRAME, keyframe = true)
        assertEquals(22, reader.nextPicture())
    }

    @Test
    fun aViewerThatPausesMidPictureStaysOn() = runTest {
        val gate = CompletableDeferred<Unit>()
        val transport = connect(gate)
        val reader = RtspReader(transport, 10.seconds)
        val client = RawClient(transport, reader)
        client.request("SETUP", "/camera/video", "Transport: RTP/AVP/TCP;unicast;interleaved=0-1")
        client.request("PLAY", "/camera")
        server.videoFrame(listOf(idr(20)), START, keyframe = true)
        testScheduler.runCurrent()
        // Paused while the picture is on its way: it finishes, and the connection stays.
        client.send("PAUSE", "/camera")
        testScheduler.runCurrent()
        gate.complete(Unit)
        var answer: RtspMessage?
        do answer = reader.next() while (answer !is RtspMessage.Response)
        assertEquals(200, answer.status)
        assertEquals(0, server.viewers.first())
        testScheduler.runCurrent()
        while (true) {
            val packet = withTimeoutOrNull(1.seconds) { reader.next() } ?: break
            assertTrue(packet is RtspMessage.Interleaved)
        }
        assertEquals(200, client.request("PLAY", "/camera").status)
        server.videoFrame(listOf(idr(22)), START + FRAME, keyframe = true)
        assertEquals(22, reader.nextPicture())
    }

    /** The size of the last NAL unit of the next picture, from its last RTP packet. */
    private suspend fun RtspReader.nextPicture(): Int {
        while (true) {
            val packet = next() as RtspMessage.Interleaved
            if (packet.channel == 0 && packet.buffer[packet.offset + 1].toInt() and 0x80 != 0) return packet.length - 12
        }
    }

    @Test
    fun onlyTheRtspConnectionCarriesTheStream() = runTest {
        val transport = connect()
        val reader = RtspReader(transport, 10.seconds)
        val client = RawClient(transport, reader)
        assertEquals(461, client.request("SETUP", "/camera/video", "Transport: RTP/AVP;unicast;client_port=5000-5001").status)
        assertEquals(455, client.request("PLAY", "/camera").status)
        assertEquals(404, client.request("SETUP", "/camera/audio", "Transport: RTP/AVP/TCP;unicast;interleaved=2-3").status)
        val setup = client.request("SETUP", "/camera/video", "Transport: RTP/AVP/TCP;unicast;interleaved=4-5")
        assertEquals("RTP/AVP/TCP;unicast;interleaved=4-5", setup.header("Transport"))
        assertTrue(setup.header("Session").orEmpty().endsWith(";timeout=60"))
        assertEquals(405, client.request("RECORD", "/camera").status)
    }

    @Test
    fun aChannelThatIsNotAByteIsRefusedAndTheConnectionStaysUp() = runTest {
        val transport = connect()
        val client = RawClient(transport, RtspReader(transport, 10.seconds))
        assertEquals(461, client.request("SETUP", "/camera/video", "Transport: RTP/AVP/TCP;unicast;interleaved=99999999999-0").status)
        assertEquals(461, client.request("SETUP", "/camera/video", "Transport: RTP/AVP/TCP;unicast;interleaved=256-257").status)
        assertEquals(461, client.request("SETUP", "/camera/video", "Transport: RTP/AVP/TCP;unicast;interleaved=0-1234").status)
        assertEquals(200, client.request("SETUP", "/camera/video", "Transport: RTP/AVP/TCP;unicast;interleaved=254-255").status)
    }

    @Test
    fun eachTrackSaysWhatTimeItsClockShows() = runTest {
        val transport = connect()
        val reader = RtspReader(transport, 10.seconds)
        val client = RawClient(transport, reader)
        client.request("SETUP", "/camera/video", "Transport: RTP/AVP/TCP;unicast;interleaved=0-1")
        client.request("PLAY", "/camera")
        server.videoFrame(listOf(idr(20)), START, keyframe = true)

        val report = reader.next() as RtspMessage.Interleaved
        assertEquals(1, report.channel)
        assertEquals(200, report.buffer[report.offset + 1].toInt() and 0xFF)
        // Seconds since 1900, then the same moment on the 90 kHz clock.
        assertEquals(START / 1_000_000 + 2_208_988_800L, report.buffer.u32(report.offset + 8))
        val time = report.buffer.u32(report.offset + 16)
        val packet = reader.next() as RtspMessage.Interleaved
        assertEquals(0, packet.channel)
        assertEquals(time, packet.buffer.u32(packet.offset + 4))
    }

    @Test
    fun leavingCountsTheViewerOut() = runTest {
        backgroundScope.encode { videoFrame(listOf(idr(300)), START, keyframe = true) }
        viewer().pictures().first()
        testScheduler.runCurrent()
        assertEquals(0, server.viewers.first())
    }

    /** Signs in by hand, for what [RtspClient] never asks. */
    private class RawClient(private val transport: RtspTransport, private val reader: RtspReader) {
        private var cseq = 0

        suspend fun request(method: String, path: String, vararg headers: String): RtspMessage.Response {
            send(method, path, *headers)
            return reader.next() as RtspMessage.Response
        }

        /** Sends a request without waiting for its answer. */
        suspend fun send(method: String, path: String, vararg headers: String) {
            val uri = "rtsp://phone.local:8554$path"
            val response = io.github.tiper.vigil.rtsp.Md5.hex(
                io.github.tiper.vigil.rtsp.Md5.hex("vigil:Vigil:secret") + ":n0:" + io.github.tiper.vigil.rtsp.Md5.hex("$method:$uri"),
            )
            val lines = listOf(
                "$method $uri RTSP/1.0",
                "CSeq: ${++cseq}",
                "Authorization: Digest username=\"vigil\", realm=\"Vigil\", nonce=\"n0\", uri=\"$uri\", response=\"$response\"",
            ) + headers
            transport.write((lines.joinToString("\r\n") + "\r\n\r\n").encodeToByteArray())
        }
    }

    /**
     * A connection in memory. With a [gate], what the server sends once playing waits for it; each
     * such write takes [pace]. Like a socket, cancelling a write closes it.
     */
    private class Pipe(gate: CompletableDeferred<Unit>?, pace: Duration = Duration.ZERO) {
        private val toServer = Channel<ByteArray>(Channel.UNLIMITED)
        private val toClient = Channel<ByteArray>(Channel.UNLIMITED)
        val client: RtspTransport = End(toClient, toServer, null)
        val server: RtspTransport = End(toServer, toClient, gate, pace)

        private class End(
            private val incoming: Channel<ByteArray>,
            private val outgoing: Channel<ByteArray>,
            private val gate: CompletableDeferred<Unit>?,
            private val pace: Duration = Duration.ZERO,
        ) : RtspTransport {
            private var pending = ByteArray(0)

            override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (pending.isEmpty()) pending = incoming.receiveCatching().getOrNull() ?: return -1
                val count = minOf(length, pending.size)
                pending.copyInto(buffer, offset, 0, count)
                pending = pending.copyOfRange(count, pending.size)
                return count
            }

            override suspend fun write(bytes: ByteArray) {
                if (bytes[0] == '$'.code.toByte()) {
                    try {
                        gate?.await()
                        delay(pace)
                    } catch (e: CancellationException) {
                        close()
                        throw e
                    }
                }
                outgoing.trySend(bytes)
            }

            override fun close() {
                incoming.close()
                outgoing.close()
            }
        }
    }

    private companion object {
        /** A moment in 2026, in microseconds since 1970. */
        const val START = 1_780_000_000_000_000L
        const val FRAME = 66_000L
    }
}
