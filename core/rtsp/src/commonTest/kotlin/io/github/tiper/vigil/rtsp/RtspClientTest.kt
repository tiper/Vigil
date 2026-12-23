package io.github.tiper.vigil.rtsp

import io.github.tiper.vigil.rtsp.RtpPackets.Companion.idr
import io.github.tiper.vigil.rtsp.RtpPackets.Companion.slice
import io.github.tiper.vigil.video.AudioFormat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource

class RtspClientTest {
    @Test
    fun theLogShowsTheAddressWithPlaceholdersForTheSignIn() = runTest {
        val password = "Gr8&c/m#1"
        val text = logged(
            RtspClient("rtsp://cam.local/live?user=admin&pwd=$password", "admin", password, FakeCamera(password, contentBase = { "$it/" }), shownPath = "/live?user={user}&pwd={password}"),
        )

        assertTrue("-> DESCRIBE rtsp://cam.local/live?user={user}&pwd={password}" in text, text)
        assertTrue("-> SETUP rtsp://cam.local/live?user={user}&pwd={password}/track1" in text, text)
        assertClean(text)
    }

    @Test
    fun theCamerasEchoesOfTheAddressShowTheSameWay() = runTest {
        val password = "Gr8&c/m#1"
        val url = "rtsp://cam.local/user=admin_password=${password}_channel=1"
        // It adds the sign-in before the host, encoded as it must be there, and gives its tracks as whole addresses.
        val camera = FakeCamera(password, contentBase = { "rtsp://admin:Gr8%26c%2Fm%231@${it.removePrefix("rtsp://")}/" }, control = { "${it}track1" })
        val text = logged(RtspClient(url, "admin", password, camera, shownPath = "/user={user}_password={password}_channel=1"))

        val shown = "rtsp://cam.local/user={user}_password={password}_channel=1/"
        assertTrue("Content-Base: $shown" in text, text)
        assertTrue("a=control:${shown}track1" in text, text)
        assertTrue("-> SETUP ${shown}track1" in text, text)
        assertClean(text)
    }

    @Test
    fun anAddressElsewhereOrOneThatCantBeShownIsntSpelledOut() = runTest {
        val camera = FakeCamera("Gr8&c/m#1", contentBase = { "rtsp://198.51.100.7/live?pwd=Gr8&c/m#1/" }, control = { "${it}track1" })
        val text = logged(RtspClient("rtsp://cam.local/live?pwd=Gr8&c/m#1", "admin", "Gr8&c/m#1", camera))

        assertTrue("-> DESCRIBE rtsp://cam.local/<stream>" in text, text)
        assertTrue("Content-Base: <other address>/," in text, text)
        assertTrue("a=control:<other address>/track1" in text, text)
        assertTrue("-> SETUP <other address>/track1" in text, text)
        assertClean(text)
    }

    @Test
    fun anotherPathOnTheCameraIsntSpelledOut() = runTest {
        val camera = FakeCamera("Gr8&c/m#1", contentBase = { "rtsp://cam.local/live/?pwd=Gr8&c/m#1/" })
        val text = logged(RtspClient("rtsp://cam.local/live?pwd=Gr8&c/m#1", "admin", "Gr8&c/m#1", camera, shownPath = "/live?pwd={password}"))

        assertTrue("Content-Base: rtsp://cam.local/<other path>/," in text, text)
        assertTrue("-> SETUP rtsp://cam.local/<other path>/track1" in text, text)
        assertClean(text)
    }

    @Test
    fun theLogSaysWhatHappenedWithoutTheSignIn() = runTest {
        val text = logged(RtspClient("rtsp://admin:secret@cam.local/live", connector = FakeCamera(password = "secret"), shownPath = "/live"))

        assertTrue("-> DESCRIBE rtsp://cam.local/live" in text, text)
        assertTrue("<- 401" in text, text)
        assertTrue("<- 200" in text, text)
        assertTrue("m=video" in text, text)
        assertFalse("secret" in text || "admin" in text, text)
        // Nor anything of how it signed in.
        assertFalse("nonce" in text || "response=" in text || "Authorization" in text, text)
    }

    /** What [client] logs playing a picture. */
    private suspend fun logged(client: RtspClient): String {
        val log = mutableListOf<String>()
        RtspLog.sink = { log += it }
        try {
            client.pictures().take(1).toList()
        } finally {
            RtspLog.sink = null
        }
        return log.joinToString("\n")
    }

    /**
     * That [text] holds nothing of the made-up sign-in, and that the log's search for the client's
     * own sign-in hid nothing. [ShownAddressTest] shows the addresses are clean without that search.
     */
    private fun assertClean(text: String) {
        assertFalse("<hidden>" in text, text)
        assertFalse("Gr8" in text || "c/m" in text || "%26" in text || "admin" in text, text)
    }

    @Test
    fun signsInWithDigestAndPlays() = runTest {
        val camera = FakeCamera(password = "secret")
        val frames = RtspClient("rtsp://admin:secret@cam.local/live", connector = camera).pictures().take(3).toList()

        assertEquals(listOf(true, false, false), frames.map { it.isKeyframe })
        assertEquals(listOf(0L, 9000L, 18000L), frames.map { it.timestamp })
        assertEquals("cam.local" to 554, camera.connectedTo)
        assertEquals(listOf("DESCRIBE", "DESCRIBE", "SETUP", "PLAY", "TEARDOWN"), camera.requests.map { it.method })
        assertEquals("rtsp://cam.local/live/track1", camera.requests.first { it.method == "SETUP" }.uri)
        assertTrue(camera.requests.none { "secret" in it.uri || "admin@" in it.uri })
        assertEquals("1234", camera.requests.last().headers["session"])
    }

    @Test
    fun cameraThatNeverAnswersFailsInsteadOfCancelling() = runTest {
        val silent = RtspConnector { _, _, _, _ -> awaitCancellation() }
        assertFailsWith<RtspException> { RtspClient("rtsp://cam.local/live", connector = silent).pictures().toList() }
        assertFailsWith<RtspException> { RtspClient("rtsp://cam.local/live", connector = silent).probe() }
    }

    @Test
    fun aCameraThatFallsSilentMidStreamFails() = runTest {
        val client = RtspClient("rtsp://cam.local/live", "admin", "secret", FakeCamera("secret"), clock = testTimeSource)
        val error = assertFailsWith<RtspException> { client.pictures().toList() }
        assertEquals(RtspException.Reason.Unreachable, error.reason)
        assertEquals(10_000, currentTime)
    }

    @Test
    fun wrongPasswordFails() = runTest {
        val camera = FakeCamera(password = "secret")
        val error = assertFailsWith<RtspException> {
            RtspClient("rtsp://cam.local/live", "admin", "nope", connector = camera).pictures().toList()
        }
        assertEquals("Wrong user name or password", error.message)
        assertFalse(camera.requests.any { it.method == "PLAY" })
    }

    @Test
    fun aLineBreakInTheSignInSendsNothingOfItsOwn() = runTest {
        val camera = FakeCamera(password = "secret")
        assertFails { RtspClient("rtsp://cam.local/live", "admin\r\nX-Injected: 1", "secret", connector = camera).pictures().toList() }
        assertTrue(camera.requests.none { "x-injected" in it.headers }, camera.requests.toString())
    }

    @Test
    fun probeReportsTheVideoWithoutPlaying() = runTest {
        val camera = FakeCamera(password = "secret")
        assertEquals(
            RtspProbe.Video("H264", 1280, 720),
            RtspClient("rtsp://cam.local/live", "admin", "secret", connector = camera).probe(),
        )
        assertEquals(listOf("DESCRIBE", "DESCRIBE"), camera.requests.map { it.method })
        assertEquals(RtspProbe.Unauthorized, RtspClient("rtsp://cam.local/live", "admin", "nope", connector = FakeCamera("secret")).probe())
    }

    @Test
    fun playsTheSoundWithTheVideo() = runTest {
        val camera = FakeCamera(password = "secret", audio = true)
        val media = RtspClient("rtsp://cam.local/live", "admin", "secret", connector = camera).media().take(5).toList()

        assertEquals(AudioFormat.Pcm16(8000, 1), (media.first() as MediaTracks).audio)
        val sound = media.filterIsInstance<AudioFrame>().single()
        assertEquals(AudioFormat.Pcm16(8000, 1), sound.format)
        assertEquals(320, sound.data.size)
        assertEquals(3, media.count { it is VideoMedia })
        val setups = camera.requests.filter { it.method == "SETUP" }
        assertEquals(listOf("rtsp://cam.local/live/track1", "rtsp://cam.local/live/track2"), setups.map { it.uri })
        assertEquals("1234", setups.last().headers["session"])
    }

    @Test
    fun withoutSoundOnlyThePictureIsSetUp() = runTest {
        val camera = FakeCamera(password = "secret", audio = true)
        RtspClient("rtsp://cam.local/live", "admin", "secret", connector = camera).pictures().take(3).toList()
        assertEquals(1, camera.requests.count { it.method == "SETUP" })
    }

    private class Request(val method: String, val uri: String, val headers: Map<String, String>)

    /** Answers like a camera with Digest auth, then streams three frames. */
    @Test
    fun findsASpeakerAndSendsAClipOnIt() = runTest {
        val found = RtspClient("rtsp://cam.local/live", "admin", "secret", FakeCamera("secret", audio = true, speaker = true))
        assertTrue(found.hasBackchannel())

        val camera = FakeCamera("secret", audio = true, speaker = true)
        RtspClient("rtsp://cam.local/live", "admin", "secret", camera).talk(ByteArray(960) { 1 })

        val setup = camera.requests.single { it.method == "SETUP" }
        assertTrue(setup.uri.endsWith("speaker"))
        assertEquals(BACKCHANNEL, setup.headers["require"])
        assertEquals(BACKCHANNEL, camera.requests.single { it.method == "PLAY" }.headers["require"])
        assertEquals(3, camera.sound.size)
        assertEquals(listOf(0, 1, 2), camera.sound.map { it[3].toInt() })
        assertEquals("TEARDOWN", camera.requests.last().method)
    }

    @Test
    fun aCameraIgnoringTheOptionHasNoSpeaker() = runTest {
        fun client() = RtspClient("rtsp://cam.local/live", "admin", "secret", FakeCamera("secret", audio = true))
        assertFalse(client().hasBackchannel())
        assertFailsWith<RtspException> { client().talk(ByteArray(960)) }
    }


    @Test
    fun signsInOnceForEveryConnection() = runTest {
        val camera = FakeCamera(password = "secret")
        val client = RtspClient("rtsp://cam.local/live", "admin", "secret", connector = camera)
        client.pictures().take(3).toList()
        camera.requests.clear()
        client.pictures().take(3).toList()

        assertEquals(listOf("DESCRIBE", "SETUP", "PLAY", "TEARDOWN"), camera.requests.map { it.method })
        assertTrue("authorization" in camera.requests.first().headers)
    }

    @Test
    fun aSignInTheCameraNoLongerTakesIsAskedForAgain() = runTest {
        // A camera that gives every connection its own nonce.
        val camera = FakeCamera(password = "secret", nonces = true)
        val client = RtspClient("rtsp://cam.local/live", "admin", "secret", connector = camera)
        client.pictures().take(3).toList()
        camera.requests.clear()
        assertEquals(3, client.pictures().take(3).toList().size)

        assertEquals(listOf("DESCRIBE", "DESCRIBE", "SETUP", "PLAY", "TEARDOWN"), camera.requests.map { it.method })
    }

    @Test
    fun aRefusedPasswordIsNotTriedAgainOnTheNextConnection() = runTest {
        val camera = FakeCamera(password = "secret")
        val client = RtspClient("rtsp://cam.local/live", "admin", "nope", connector = camera)
        repeat(2) { assertFailsWith<RtspException> { client.pictures().toList() } }
        assertEquals(listOf(false, true, false, true), camera.requests.map { "authorization" in it.headers })
    }

    @Test
    fun keepsAliveWithGetParameterOnceTheCameraSaysItTakesIt() = runTest {
        assertEquals(listOf("OPTIONS", "GET_PARAMETER", "GET_PARAMETER"), keepAlives(FakeCamera("secret", streaming = backgroundScope)))
    }

    @Test
    fun keepsAliveWithOptionsWhereGetParameterIsRefused() = runTest {
        val refusing = FakeCamera("secret", streaming = backgroundScope, getParameter = "405 Method Not Allowed")
        assertEquals(listOf("OPTIONS", "GET_PARAMETER", "OPTIONS"), keepAlives(refusing))
        val unlisted = FakeCamera("secret", streaming = backgroundScope, public = "OPTIONS, DESCRIBE, SETUP, PLAY, TEARDOWN")
        assertEquals(listOf("OPTIONS", "OPTIONS", "OPTIONS"), keepAlives(unlisted))
    }

    @Test
    fun aRefusalThatDoesNotSayWhatItRefusesIsTakenForTheKeepAlives() = runTest {
        val refusing = FakeCamera("secret", streaming = backgroundScope, getParameter = "405 Method Not Allowed", numbersGetParameter = false)
        assertEquals(listOf("OPTIONS", "GET_PARAMETER", "OPTIONS"), keepAlives(refusing))
    }

    @Test
    fun aCameraThatHangsUpOnGetParameterIsKeptAliveWithOptionsFromThenOn() = runTest {
        val camera = FakeCamera("secret", streaming = backgroundScope, getParameter = null)
        val client = RtspClient("rtsp://cam.local/live", "admin", "secret", connector = camera)
        val error = assertFailsWith<RtspException> { client.pictures().toList() }
        assertEquals(RtspException.Reason.Dropped, error.reason)
        assertTrue("GET_PARAMETER" in camera.requests.map { it.method })

        camera.requests.clear()
        client.pictures().take(95).toList()
        assertEquals(listOf("OPTIONS", "OPTIONS", "OPTIONS"), camera.requests.map { it.method }.dropWhile { it != "PLAY" }.drop(1).dropLast(1))
    }

    /** What keeps a session going for a minute and a half, with a 60-second session timeout. */
    private suspend fun keepAlives(camera: FakeCamera): List<String> {
        RtspClient("rtsp://cam.local/live", "admin", "secret", connector = camera).pictures().take(95).toList()
        return camera.requests.map { it.method }.dropWhile { it != "PLAY" }.drop(1).dropLast(1)
    }

    @Test
    fun aCameraThatWantsOptionsFirstGetsThem() = runTest {
        val camera = FakeCamera("secret", optionsFirst = OptionsFirst.Refuses)
        val client = RtspClient("rtsp://cam.local/live", "admin", "secret", connector = camera)
        assertEquals(3, client.pictures().take(3).toList().size)
        assertEquals(listOf("DESCRIBE", "OPTIONS", "DESCRIBE", "DESCRIBE", "SETUP", "PLAY", "TEARDOWN"), camera.requests.map { it.method })

        // From then on, OPTIONS goes first.
        camera.requests.clear()
        client.pictures().take(3).toList()
        assertEquals(listOf("OPTIONS", "DESCRIBE", "SETUP", "PLAY", "TEARDOWN"), camera.requests.map { it.method })
    }

    @Test
    fun optionsAnsweredWithAnEarlierConnectionsSignInDoNotMakeItRight() = runTest {
        // Vigil's own phone cameras answer OPTIONS without looking at the sign-in, and give each
        // connection a nonce of its own.
        val camera = FakeCamera("secret", optionsFirst = OptionsFirst.Refuses, nonces = true)
        val client = RtspClient("rtsp://cam.local/live", "admin", "secret", connector = camera)
        client.pictures().take(3).toList()

        camera.requests.clear()
        assertEquals(3, client.pictures().take(3).toList().size)
        assertEquals(listOf("OPTIONS", "DESCRIBE", "DESCRIBE", "SETUP", "PLAY", "TEARDOWN"), camera.requests.map { it.method })
    }

    @Test
    fun aCameraThatHangsUpWithoutOptionsIsAskedThemOnAnotherConnection() = runTest {
        val camera = FakeCamera("secret", optionsFirst = OptionsFirst.HangsUp)
        assertEquals(3, RtspClient("rtsp://cam.local/live", "admin", "secret", connector = camera).pictures().take(3).toList().size)
        assertEquals(2, camera.connections)
        assertEquals(listOf("DESCRIBE", "OPTIONS", "DESCRIBE", "DESCRIBE", "SETUP", "PLAY", "TEARDOWN"), camera.requests.map { it.method })
    }

    @Test
    fun aCameraThatHangsUpOnTheLastSignInIsSignedInAfreshFromThenOn() = runTest {
        val camera = FakeCamera("secret", nonces = true, hangsUpOnStaleSignIn = true)
        val client = RtspClient("rtsp://cam.local/live", "admin", "secret", connector = camera)
        client.pictures().take(3).toList()

        // Hung up on, it asks again without the sign-in, not with OPTIONS first.
        camera.requests.clear()
        assertEquals(3, client.pictures().take(3).toList().size)
        assertEquals(listOf("DESCRIBE", "DESCRIBE", "DESCRIBE", "SETUP", "PLAY", "TEARDOWN"), camera.requests.map { it.method })
        assertEquals(listOf(true, false, true), camera.requests.take(3).map { "authorization" in it.headers })

        // And no longer opens with one it took before.
        camera.requests.clear()
        client.pictures().take(3).toList()
        assertEquals(listOf("DESCRIBE", "DESCRIBE", "SETUP", "PLAY", "TEARDOWN"), camera.requests.map { it.method })
        assertEquals(4, camera.connections)
    }

    @Test
    fun aCameraThatSaysNothingOnceFailsOnceAndIsNotAskedOptionsFromThenOn() = runTest {
        val camera = FakeCamera("secret", silentConnections = 1)
        val client = RtspClient("rtsp://cam.local/live", "admin", "secret", connector = camera)
        val error = assertFailsWith<RtspException> { client.pictures().toList() }
        assertEquals(RtspException.Reason.Unreachable, error.reason)
        // Its time to describe the stream, and a little for OPTIONS, in case it waited for those.
        assertEquals(12_500, currentTime)
        assertEquals(1, camera.connections)

        camera.requests.clear()
        client.pictures().take(3).toList()
        assertEquals("DESCRIBE", camera.requests.first().method)
    }

    @Test
    fun aCameraThatSaysNothingWithoutOptionsPlaysOnTheSameConnection() = runTest {
        val camera = FakeCamera("secret", optionsFirst = OptionsFirst.SaysNothing)
        val client = RtspClient("rtsp://cam.local/live", "admin", "secret", connector = camera)
        assertEquals(3, client.pictures().take(3).toList().size)
        assertEquals(1, camera.connections)
        assertEquals(listOf("DESCRIBE", "OPTIONS", "DESCRIBE", "DESCRIBE", "SETUP", "PLAY", "TEARDOWN"), camera.requests.map { it.method })

        // From then on, OPTIONS goes first, and nothing is waited for.
        camera.requests.clear()
        val before = currentTime
        client.pictures().take(3).toList()
        assertEquals(listOf("OPTIONS", "DESCRIBE", "SETUP", "PLAY", "TEARDOWN"), camera.requests.map { it.method })
        assertEquals(before, currentTime)
    }

    @Test
    fun anAnswerThatComesLateIsNotTakenForTheNext() = runTest {
        // Slow to describe the stream, it answers just as OPTIONS are asked.
        val camera = FakeCamera("secret", optionsFirst = OptionsFirst.AnswersLate)
        val client = RtspClient("rtsp://cam.local/live", "admin", "secret", connector = camera)
        assertEquals(3, client.pictures().take(3).toList().size)
    }

    @Test
    fun aCameraThatWantsANewNonceForEveryRequestIsGivenIt() = runTest {
        val camera = FakeCamera("secret", audio = true, oneTimeNonces = true)
        assertEquals(4, RtspClient("rtsp://cam.local/live", "admin", "secret", connector = camera).media().take(5).toList().count { it !is MediaTracks })
        assertEquals(listOf("DESCRIBE", "DESCRIBE", "SETUP", "SETUP", "SETUP", "SETUP", "PLAY", "PLAY", "TEARDOWN"), camera.requests.map { it.method })
    }

    @Test
    fun aKeepAliveRefusedForItsNonceIsSentAgainWithTheNewOne() = runTest {
        val camera = FakeCamera("secret", streaming = backgroundScope, oneTimeNonces = true)
        val sent = keepAlives(camera).filter { it != "PLAY" }
        assertEquals(listOf("OPTIONS", "GET_PARAMETER", "GET_PARAMETER", "GET_PARAMETER", "GET_PARAMETER"), sent)
    }

    @Test
    fun aPasswordChangedWhileWatchingIsNotTriedAgainAndAgain() = runTest {
        // A camera that wants even OPTIONS signed, so they're refused too.
        val camera = FakeCamera("secret", streaming = backgroundScope, oneTimeNonces = true, public = "OPTIONS, DESCRIBE, SETUP, PLAY, TEARDOWN", signsOptions = true)
        backgroundScope.launch {
            while (camera.requests.none { it.method == "PLAY" }) delay(100)
            camera.password = "changed"
        }
        // The first refusal may be its nonce, so it's signed afresh once; after that, each keep-alive is sent once.
        assertEquals(listOf("OPTIONS", "OPTIONS", "OPTIONS", "OPTIONS"), keepAlives(camera).filter { it != "PLAY" })
    }

    @Test
    fun aWrongPasswordIsTriedOnceEvenWhereEveryRefusalHasItsOwnNonce() = runTest {
        val camera = FakeCamera("secret", oneTimeNonces = true)
        val error = assertFailsWith<RtspException> { RtspClient("rtsp://cam.local/live", "admin", "nope", connector = camera).pictures().toList() }
        assertEquals(RtspException.Reason.Unauthorized, error.reason)
        assertEquals(listOf(false, true), camera.requests.map { "authorization" in it.headers })
    }

    @Test
    fun refusalsThatAreNotAboutThePasswordSayWhatTheyAre() = runTest {
        suspend fun reason(setup: String) = assertFailsWith<RtspException> {
            RtspClient("rtsp://cam.local/live", "admin", "secret", connector = FakeCamera("secret", setup = setup)).pictures().toList()
        }.reason
        assertEquals(RtspException.Reason.Busy, reason("453 Not Enough Bandwidth"))
        assertEquals(RtspException.Reason.Busy, reason("503 Service Unavailable"))
        assertEquals(RtspException.Reason.Forbidden, reason("403 Forbidden"))
        assertEquals(RtspException.Reason.NotFound, reason("404 Not Found"))
        assertEquals(RtspException.Reason.Unsupported, reason("461 Unsupported Transport"))
        assertEquals(RtspException.Reason.Dropped, reason("500 Internal Server Error"))
    }

    private enum class OptionsFirst { Refuses, HangsUp, SaysNothing, AnswersLate }

    /**
     * Answers like a camera with Digest auth, then streams three frames, or a frame a second for
     * as long as [streaming] lasts.
     *
     * @param nonces whether each connection has its own nonce, which earlier ones' sign-ins don't take.
     * @param hangsUpOnStaleSignIn whether it hangs up on such a sign-in instead of asking again.
     * @param numbersGetParameter whether its answer to GET_PARAMETER has the request's CSeq.
     * @param oneTimeNonces whether a nonce is good for one request only.
     * @param setup what it answers SETUP with.
     * @param signsOptions whether, with [oneTimeNonces], OPTIONS needs a sign-in too.
     * @param silentConnections how many connections, the first ones, get no answer to DESCRIBE.
     * @param contentBase the Content-Base it answers a DESCRIBE of an address with.
     * @param control its video track's `a=control`, given that base.
     */
    private class FakeCamera(
        var password: String,
        private val audio: Boolean = false,
        private val speaker: Boolean = false,
        private val streaming: CoroutineScope? = null,
        private val public: String = "OPTIONS, DESCRIBE, SETUP, PLAY, GET_PARAMETER, TEARDOWN",
        private val getParameter: String? = "200 OK",
        private val numbersGetParameter: Boolean = true,
        private val optionsFirst: OptionsFirst? = null,
        private val nonces: Boolean = false,
        private val hangsUpOnStaleSignIn: Boolean = false,
        private val silentConnections: Int = 0,
        private val oneTimeNonces: Boolean = false,
        private val setup: String = "200 OK",
        private val signsOptions: Boolean = false,
        private val contentBase: (uri: String) -> String = { "rtsp://cam.local/live/" },
        private val control: (base: String) -> String = { "track1" },
    ) : RtspConnector {
        val requests = ArrayList<Request>()
        val sound = ArrayList<ByteArray>()
        var connectedTo: Pair<String, Int>? = null
        var connections = 0

        override suspend fun connect(host: String, port: Int, secure: Boolean, certificate: String?): RtspTransport {
            connectedTo = host to port
            return Connection(if (nonces) "abc${connections++}" else "abc".also { connections++ }, silent = connections <= silentConnections)
        }

        private inner class Connection(private var nonce: String, private val silent: Boolean) : RtspTransport {
            private val incoming = Channel<ByteArray>(Channel.UNLIMITED)
            private var pending = ByteArray(0)
            private var asked = false

            /** The CSeq of a DESCRIBE whose answer comes with the next request. */
            private var late: String? = null
            private var open = true

            override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (pending.isEmpty()) pending = incoming.receiveCatching().getOrNull() ?: return -1
                val count = minOf(length, pending.size)
                pending.copyInto(buffer, offset, 0, count)
                pending = pending.copyOfRange(count, pending.size)
                return count
            }

            override suspend fun write(bytes: ByteArray) {
                if (bytes[0] == '$'.code.toByte()) {
                    sound += bytes.copyOfRange(4, bytes.size)
                    return
                }
                val lines = bytes.decodeToString().trim().split("\r\n")
                val (method, uri) = lines.first().split(' ')
                val headers = lines.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                requests += Request(method, uri, headers)
                val cseq = headers.getValue("cseq")
                if (oneTimeNonces && (method in SIGNED || signsOptions && method == "OPTIONS")) {
                    val expected = Md5.hex("${Md5.hex("admin:cam:$password")}:$nonce:${Md5.hex("$method:$uri")}")
                    nonce = "once${requests.size}"
                    if ("response=\"$expected\"" !in headers["authorization"].orEmpty()) {
                        return respond(cseq, "401 Unauthorized", "WWW-Authenticate: Digest realm=\"cam\", nonce=\"$nonce\"")
                    }
                }
                when (method) {
                    "OPTIONS" -> if (!silent) {
                        late?.let { respond(it, "401 Unauthorized", "WWW-Authenticate: Digest realm=\"cam\", nonce=\"$nonce\"") }
                        late = null
                        asked = true
                        respond(cseq, "200 OK", "Public: $public")
                    }
                    "DESCRIBE" -> {
                        val expected = Md5.hex("${Md5.hex("admin:cam:$password")}:$nonce:${Md5.hex("DESCRIBE:$uri")}")
                        val authorization = headers["authorization"]
                        when {
                            silent -> Unit
                            hangsUpOnStaleSignIn && authorization != null && "nonce=\"$nonce\"" !in authorization -> close()
                            optionsFirst == OptionsFirst.SaysNothing && !asked -> Unit
                            optionsFirst == OptionsFirst.AnswersLate && !asked -> late = cseq
                            optionsFirst == OptionsFirst.Refuses && !asked -> respond(cseq, "455 Method Not Valid in This State")
                            optionsFirst == OptionsFirst.HangsUp && !asked -> close()
                            oneTimeNonces || headers["authorization"]?.contains("response=\"$expected\"") == true ->
                                respond(cseq, "200 OK", "Content-Base: ${contentBase(uri)}", body = sdp("require" in headers, contentBase(uri)))
                            else -> respond(cseq, "401 Unauthorized", "WWW-Authenticate: Digest realm=\"cam\", nonce=\"$nonce\"")
                        }
                    }
                    "SETUP" -> {
                        val channels = if (uri.endsWith("track2")) "2-3" else "0-1"
                        respond(cseq, setup, "Transport: RTP/AVP/TCP;unicast;interleaved=$channels", "Session: 1234;timeout=60")
                    }
                    "PLAY" -> {
                        respond(cseq, "200 OK", "Session: 1234")
                        if (audio) {
                            // 20 ms of μ-law silence.
                            val packet = byteArrayOf(0x80.toByte(), 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 2) + ByteArray(160) { 0xFF.toByte() }
                            incoming.send(byteArrayOf('$'.code.toByte(), 2, 0, packet.size.toByte()) + packet)
                        }
                        val rtp = RtpPackets()
                        fun send(i: Int, nals: List<ByteArray>) = rtp.frame(5000L + i * 9000, nals).forEach { packet ->
                            incoming.trySend(byteArrayOf('$'.code.toByte(), 0, (packet.size shr 8).toByte(), packet.size.toByte()) + packet)
                        }
                        listOf(listOf(idr(400)), listOf(slice(120)), listOf(slice(80))).forEachIndexed(::send)
                        streaming?.launch {
                            var i = 3
                            while (open) {
                                delay(1.seconds)
                                send(i++, listOf(slice(80)))
                            }
                        }
                    }
                    "GET_PARAMETER" -> if (getParameter == null) close() else respond(cseq.takeIf { numbersGetParameter }, getParameter)
                    "TEARDOWN" -> respond(cseq, "200 OK")
                }
            }

            override fun close() {
                open = false
                incoming.close()
            }

            private suspend fun respond(cseq: String?, status: String, vararg headers: String, body: String = "") {
                val text = buildString {
                    append("RTSP/1.0 $status\r\n")
                    if (cseq != null) append("CSeq: $cseq\r\n")
                    headers.forEach { append(it).append("\r\n") }
                    if (body.isNotEmpty()) append("Content-Type: application/sdp\r\nContent-Length: ${body.length}\r\n")
                    append("\r\n").append(body)
                }
                incoming.send(text.encodeToByteArray())
            }
        }

        private fun sdp(backchannel: Boolean, base: String): String = buildString {
            append(SDP).append("a=control:${control(base)}\r\n")
            if (audio) append(AUDIO_SDP)
            if (speaker && backchannel) append(SPEAKER_SDP)
        }

        private companion object {
            val SIGNED = setOf("DESCRIBE", "SETUP", "PLAY", "GET_PARAMETER")
            val SPEAKER_SDP = "m=audio 0 RTP/AVP 0\r\na=control:speaker\r\na=rtpmap:0 PCMU/8000\r\na=sendonly\r\n"
            val SDP = listOf(
                "v=0", "s=Camera", "t=0 0", "m=video 0 RTP/AVP 96", "a=rtpmap:96 H264/90000",
                "a=fmtp:96 packetization-mode=1;sprop-parameter-sets=Z0LAH9kAUAW7ARAAAAMAEAAAAwFA8YMkgA==,aMuDyyA=",
            ).joinToString("\r\n", postfix = "\r\n")
            val AUDIO_SDP = "m=audio 0 RTP/AVP 0\r\na=rtpmap:0 PCMU/8000\r\na=control:track2\r\n"
        }
    }
}
