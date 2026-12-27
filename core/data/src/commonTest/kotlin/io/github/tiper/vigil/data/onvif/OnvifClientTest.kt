package io.github.tiper.vigil.data.onvif

import io.github.tiper.vigil.data.remote.AuthenticatedHttpClients
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.datetime.toLocalDateTime
import kotlinx.io.IOException

class OnvifClientTest {
    private val device = "http://10.0.0.5/onvif/device_service"
    private val sent = mutableListOf<String>()
    private val lock = Mutex()

    private fun envelope(body: String) = """<s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope"><s:Body>$body</s:Body></s:Envelope>"""

    private fun profile(token: String) = """<Profiles token="$token"><Name>$token</Name></Profiles>"""

    /** A device answering what's sent by the first of [answers] whose name is in the request, unless it's [refusing] it. */
    private fun client(
        ptz: Boolean = true,
        onRequest: suspend (String) -> Unit = {},
        refusing: (String) -> Boolean = { false },
        vararg answers: Pair<String, String>,
    ) = OnvifClient(
        OnvifSoapClient(
            CameraHttpDataSource(
                AuthenticatedHttpClients(
                    HttpClient(
                        MockEngine { request ->
                            val text = (request.body as TextContent).text
                            lock.withLock { sent += text }
                            onRequest(text)
                            val capabilities = "GetCapabilities" to "<GetCapabilitiesResponse><Capabilities>" +
                                "<Media><XAddr>http://10.0.0.5/media</XAddr></Media>" +
                                (if (ptz) "<PTZ><XAddr>http://10.0.0.5/ptz</XAddr></PTZ>" else "") +
                                "<Events><XAddr>http://10.0.0.5/events</XAddr></Events>" +
                                "</Capabilities></GetCapabilitiesResponse>"
                            val answer = (answers.toList() + capabilities).firstOrNull { (name, _) -> name in text }?.second
                            if (answer == null || refusing(text)) respondError(HttpStatusCode.BadRequest) else respond(envelope(answer))
                        },
                    ),
                ),
            ),
        ),
    )

    @Test
    fun asksAboutARecordersProfilesAtOnce() = runTest {
        val tokens = (1..3).map { "ch$it" }
        val allAsked = CompletableDeferred<Unit>()
        val client = client(
            onRequest = { text ->
                if ("GetStreamUri" in text) {
                    val asked = lock.withLock { sent.filter { "GetStreamUri" in it } }
                    if (tokens.all { token -> asked.any { ">$token<" in it } }) allAsked.complete(Unit)
                    allAsked.await()
                }
            },
            answers = arrayOf(
                "GetProfiles" to "<GetProfilesResponse>${tokens.joinToString("") { profile(it) }}</GetProfilesResponse>",
                "GetStreamUri" to "<GetStreamUriResponse><MediaUri><Uri>rtsp://10.0.0.5/live</Uri></MediaUri></GetStreamUriResponse>",
                "GetSnapshotUri" to "<GetSnapshotUriResponse><MediaUri><Uri>http://10.0.0.5/still</Uri></MediaUri></GetSnapshotUriResponse>",
            ),
        )

        val profiles = withContext(Dispatchers.Default) { withTimeout(5.seconds) { client.inspect(device, null) } }.profiles

        assertEquals(tokens, profiles.map { it.token })
        assertEquals("rtsp://10.0.0.5/live", profiles.first().rtspUrl)
        assertEquals("http://10.0.0.5/still", profiles.last().snapshotUrl)
    }

    /** What [uri], as the camera words it, comes out as, with the sign-in found in it. */
    private suspend fun streamAt(uri: String) = client(
        answers = arrayOf(
            "GetProfiles" to "<GetProfilesResponse>${profile("main")}</GetProfilesResponse>",
            "GetStreamUri" to "<GetStreamUriResponse><MediaUri><Uri>${uri.xmlEscaped()}</Uri></MediaUri></GetStreamUriResponse>",
        ),
    ).inspect(device, null).profiles.single()

    @Test
    fun aStreamsAddressIsKeptToTheLetterButForItsHost() = runTest {
        val addresses = listOf(
            ":554/cam/realmonitor?channel=1&subtype=0&unicast=true&proto=Onvif",
            ":554/Streaming/Channels/101?transportmode=unicast&profile=Profile_1",
            ":554/user=admin_password=tlJwpbo6_channel=1_stream=0.sdp?real_stream",
            "/onvif-media/media.amp?profile=profile_1_h264&sessiontimeout=60&streamtype=unicast",
            ":8554//live//ch0",
            ":554/?inst=1",
            "/live?",
            "/live/",
            "/media/video1?x=a%2Fb+c&y=",
            "/ch:1/@main;tcp?list=1|2&path=/x/y",
            "",
        )
        assertEquals(addresses.map { "rtsp://10.0.0.5$it" }, addresses.map { streamAt("rtsp://192.0.2.10$it").rtspUrl })
    }

    @Test
    fun theSignInInAStreamsAddressIsKeptApartFromIt() = runTest {
        val stream = streamAt("rtsp://viewer:p%40ss@192.0.2.10:554/live")
        assertEquals("rtsp://10.0.0.5:554/live", stream.rtspUrl)
        assertEquals(Credentials("viewer", "p@ss"), stream.credentials)
        assertNull(streamAt("rtsp://192.0.2.10:554/live").credentials)
    }

    @Test
    fun aProfileSaysHowItsVideoIsEncoded() = runTest {
        fun encoder(encoding: String) = """<Profiles token="$encoding"><VideoEncoderConfiguration><Encoding>$encoding</Encoding></VideoEncoderConfiguration></Profiles>"""
        val client = client(
            answers = arrayOf(
                "GetProfiles" to "<GetProfilesResponse>${encoder("JPEG")}${encoder("H264")}${profile("unsaid")}</GetProfilesResponse>",
                "GetStreamUri" to "<GetStreamUriResponse><MediaUri><Uri>rtsp://10.0.0.5/live</Uri></MediaUri></GetStreamUriResponse>",
            ),
        )
        assertEquals(listOf("JPEG", "H264", null), client.inspect(device, null).profiles.map { it.encoding })
    }

    @Test
    fun theFivePtzOperationsSpeakPtz() = runTest {
        val client = client(
            answers = arrayOf(
                "GetStatus" to """<GetStatusResponse><PTZStatus><Position><PanTilt x="100" y="200"/></Position></PTZStatus></GetStatusResponse>""",
                "GetPresets" to """<GetPresetsResponse><Preset token="1"><Name>Gate</Name></Preset></GetPresetsResponse>""",
                "Move" to "<Moved/>",
                "Stop" to "<Stopped/>",
                "Preset" to "<Done/>",
            ),
        )
        val token = "main<1>"
        val velocity = PtzVelocity(pan = 0.5f)

        client.move(device, token, null, velocity)
        client.stop(device, token, null)
        assertEquals("Gate", client.presets(device, token, null).single().name)
        client.goToPreset(device, token, null, "1")
        client.step(device, token, null, velocity)

        val operations = listOf("ContinuousMove", "Stop", "GetPresets", "GotoPreset", "GetStatus", "AbsoluteMove")
        for (operation in operations) {
            val request = assertNotNull(sent.firstOrNull { "<$operation " in it }, operation)
            assertTrue("""<$operation xmlns="http://www.onvif.org/ver20/ptz/wsdl"><ProfileToken>main&lt;1&gt;</ProfileToken>""" in request, request)
        }
    }

    @Test
    fun restartingAsksTheDeviceService() = runTest {
        val client = client(answers = arrayOf("SystemReboot" to "<SystemRebootResponse><Message>Rebooting</Message></SystemRebootResponse>"))

        client.reboot(device, null)

        assertTrue(sent.any { """<SystemReboot xmlns="http://www.onvif.org/ver10/device/wsdl"/>""" in it }, sent.toString())
    }

    @Test
    fun aRefusedRestartFails() = runTest {
        val client = client()

        assertFails { client.reboot(device, null) }
    }

    @Test
    fun infoReadsTheDeviceAndItsClock() = runTest {
        val client = client(
            answers = arrayOf(
                "GetSystemDateAndTime" to "<GetSystemDateAndTimeResponse><SystemDateAndTime><UTCDateTime>" +
                    "<Date><Year>2001</Year><Month>2</Month><Day>3</Day></Date><Time><Hour>4</Hour><Minute>5</Minute><Second>6</Second></Time>" +
                    "</UTCDateTime></SystemDateAndTime></GetSystemDateAndTimeResponse>",
                "GetDeviceInformation" to "<GetDeviceInformationResponse><Manufacturer>Acme</Manufacturer><Model>Dome</Model>" +
                    "<FirmwareVersion> 1.2 </FirmwareVersion><SerialNumber></SerialNumber></GetDeviceInformationResponse>",
            ),
        )

        val info = client.information(device, null)

        assertEquals(listOf("Acme", "Dome", "1.2", null, null), listOf(info.manufacturer, info.model, info.firmware, info.serialNumber, info.hardwareId))
        assertEquals("10.0.0.5", info.address)
        // A camera stuck in 2001 is years slow.
        assertTrue(assertNotNull(info.clockOffset).isNegative())
    }

    @Test
    fun aCameraThatWontTellTheTimeStillGivesItsInfo() = runTest {
        val client = client(answers = arrayOf("GetDeviceInformation" to "<GetDeviceInformationResponse><Model>Dome</Model></GetDeviceInformationResponse>"))

        val info = client.information(device, null)

        assertEquals("Dome", info.model)
        assertEquals(null, info.clockOffset)
    }

    @Test
    fun settingTheClockSendsUtcByHand() = runTest {
        val client = client(answers = arrayOf("SetSystemDateAndTime" to "<SetSystemDateAndTimeResponse/>"))

        client.setClock(device, null)

        val request = assertNotNull(sent.firstOrNull { "SetSystemDateAndTime" in it })
        assertTrue("<DateTimeType>Manual</DateTimeType>" in request, request)
        assertTrue("<UTCDateTime><Date xmlns=\"http://www.onvif.org/ver10/schema\"><Year>" in request, request)
    }

    @Test
    fun aYearSince1900IsRead() = runTest {
        val year = kotlin.time.Clock.System.now().toLocalDateTime(kotlinx.datetime.TimeZone.UTC).year
        val client = client(
            answers = arrayOf(
                "GetSystemDateAndTime" to "<GetSystemDateAndTimeResponse><SystemDateAndTime><UTCDateTime>" +
                    "<Date><Year>${year - 1900}</Year><Month>1</Month><Day>1</Day></Date><Time><Hour>0</Hour><Minute>0</Minute><Second>0</Second></Time>" +
                    "</UTCDateTime></SystemDateAndTime></GetSystemDateAndTimeResponse>",
                "GetDeviceInformation" to "<GetDeviceInformationResponse/>",
            ),
        )

        val offset = assertNotNull(client.information(device, null).clockOffset)

        // 1 January this year: up to a year slow, not 1900 years.
        assertTrue(offset.inWholeDays in -366..0, offset.toString())
    }

    @Test
    fun homeIsAskedOfThePtzService() = runTest {
        val client = client(answers = arrayOf("HomePosition" to "<Done/>"))

        client.goHome(device, "main", null)
        client.setHome(device, "main", null)

        for (operation in listOf("GotoHomePosition", "SetHomePosition")) {
            assertTrue(sent.any { """<$operation xmlns="http://www.onvif.org/ver20/ptz/wsdl"><ProfileToken>main</ProfileToken>""" in it }, sent.toString())
        }
    }

    private fun node(token: String, zooms: Boolean) = """<PTZNode token="$token"><SupportedPTZSpaces><ContinuousPanTiltVelocitySpace/>""" +
        (if (zooms) "<ContinuousZoomVelocitySpace/>" else "") + "</SupportedPTZSpaces></PTZNode>"

    private fun nodes(vararg nodes: String) = "GetNodes" to "<GetNodesResponse>${nodes.joinToString("")}</GetNodesResponse>"

    private fun position(x: String, y: String) = "GetStatus" to
        """<GetStatusResponse><PTZStatus><Position><PanTilt x="$x" y="$y"/><Zoom x="1"/></Position></PTZStatus></GetStatusResponse>"""

    @Test
    fun onlyACameraThatSaysItZoomsDoes() = runTest {
        assertFalse(client(answers = arrayOf(nodes(node("a", zooms = false)))).canZoom(device, "main", null))
        assertTrue(client(answers = arrayOf(nodes(node("a", zooms = true)), position("0.5", "-0.25"))).canZoom(device, "main", null))
        assertTrue(client(answers = arrayOf(nodes(node("a", zooms = true)))).canZoom(device, "main", null), "its position unknown")
        assertFalse(client(ptz = false).canZoom(device, "main", null))
    }

    @Test
    fun aServerThatClaimsAZoomForAnyCameraIsNotBelieved() = runTest {
        val client = client(answers = arrayOf(nodes(node("PTZNODETOKEN", zooms = true)), position("1300", "350")))
        assertFalse(client.canZoom(device, "main", null))
    }

    @Test
    fun aCameraThatDoesntSayWhereItPointsIsntGuessedToZoom() = runTest {
        var silent = true
        val client = client(
            onRequest = { if (silent && "GetStatus" in it) throw IOException("no answer") },
            answers = arrayOf(nodes(node("PTZNODETOKEN", zooms = true)), position("1300", "350")),
        )
        assertFails { client.canZoom(device, "main", null) }
        silent = false
        assertFalse(client.canZoom(device, "main", null))
    }

    @Test
    fun aCameraPutInAnothersPlaceIsAskedWhetherItZooms() = runTest {
        val client = client(
            answers = arrayOf(nodes(node("a", zooms = false)), "GetProfiles" to "<GetProfilesResponse>${profile("main")}</GetProfilesResponse>"),
        )
        repeat(2) { client.canZoom(device, "main", null) }
        assertEquals(1, sent.count { "GetNodes" in it }, "its answer is kept")

        client.inspect(device, null)
        client.canZoom(device, "main", null)
        assertEquals(2, sent.count { "GetNodes" in it })
    }

    @Test
    fun aCameraThatRefusesToSayWhetherItZoomsIsMetAnew() = runTest {
        var refusing = true
        val client = client(refusing = { refusing && "GetNodes" in it }, answers = arrayOf(nodes(node("a", zooms = false))))
        assertFailsWith<OnvifException> { client.canZoom(device, "main", null) }
        refusing = false
        assertFalse(client.canZoom(device, "main", null))
        assertEquals(2, sent.count { "GetCapabilities" in it })
    }

    @Test
    fun aRecordersChannelsZoomEachForThemselves() = runTest {
        fun channel(token: String, node: String) =
            """<Profiles token="$token"><Name>$token</Name><PTZConfiguration><NodeToken>$node</NodeToken></PTZConfiguration></Profiles>"""
        val client = client(
            answers = arrayOf(
                nodes(node("dome", zooms = true), node("mini", zooms = false)),
                "GetProfiles" to "<GetProfilesResponse>${channel("ch1", "dome")}${channel("ch2", "mini")}</GetProfilesResponse>",
            ),
        )
        assertTrue(client.canZoom(device, "ch1", null))
        assertFalse(client.canZoom(device, "ch2", null))
    }

    @Test
    fun withoutPtzStoppingDoesNothing() = runTest {
        val client = client(ptz = false)

        client.stop(device, "main", null)
        assertEquals(emptyList(), client.presets(device, "main", null))
        assertEquals(emptyList(), sent.filter { "<Stop " in it })
    }

    /** What an Axis camera answers: every subscription at one address, told apart by a reference parameter. */
    private val axisSubscription = """<tev:CreatePullPointSubscriptionResponse xmlns:tev="http://www.onvif.org/ver10/events/wsdl" """ +
        """xmlns:wsa5="http://www.w3.org/2005/08/addressing" xmlns:wsnt="http://docs.oasis-open.org/wsn/b-2">""" +
        "<tev:SubscriptionReference><wsa5:Address>http://10.0.0.5/onvif/services</wsa5:Address>" +
        """<wsa5:ReferenceParameters><dom0:SubscriptionId xmlns:dom0="http://www.axis.com/2009/event">7</dom0:SubscriptionId></wsa5:ReferenceParameters>""" +
        "</tev:SubscriptionReference><wsnt:CurrentTime>2026-11-12T10:00:00Z</wsnt:CurrentTime>" +
        "<wsnt:TerminationTime>2026-11-12T10:10:00Z</wsnt:TerminationTime></tev:CreatePullPointSubscriptionResponse>"

    private val aPerson = """<tev:PullMessagesResponse xmlns:tev="http://www.onvif.org/ver10/events/wsdl" xmlns:wsnt="http://docs.oasis-open.org/wsn/b-2" """ +
        """xmlns:tt="http://www.onvif.org/ver10/schema"><wsnt:NotificationMessage><wsnt:Topic>tns1:RuleEngine/MyRuleDetector/PeopleDetect</wsnt:Topic>""" +
        """<wsnt:Message><tt:Message PropertyOperation="Changed"><tt:Data><tt:SimpleItem Name="State" Value="true"/></tt:Data></tt:Message>""" +
        "</wsnt:Message></wsnt:NotificationMessage></tev:PullMessagesResponse>"

    @Test
    fun aSubscriptionsReferenceParametersGoBackWithEveryRequest() = runTest {
        val client = client(
            answers = arrayOf(
                "CreatePullPointSubscription" to axisSubscription,
                "PullMessages" to aPerson,
                "Unsubscribe" to "<UnsubscribeResponse/>",
            ),
        )

        // In real time: the time unsubscribing is given would otherwise be skipped while the device answers.
        assertEquals(Detection.Person, withContext(Dispatchers.Default) { client.detections(device, null).first() })

        val echoed = """<SubscriptionId xmlns="http://www.axis.com/2009/event" a:IsReferenceParameter="true" """ +
            """xmlns:a="http://www.w3.org/2005/08/addressing">7</SubscriptionId></s:Header>"""
        for (operation in listOf("<PullMessages ", "<Unsubscribe ")) {
            val request = assertNotNull(sent.firstOrNull { operation in it }, operation)
            assertTrue(echoed in request, request)
        }
        assertFalse("SubscriptionId" in sent.first { "<CreatePullPointSubscription " in it })
    }

    @Test
    fun aSubscriptionWithoutReferenceParametersSendsNone() = runTest {
        val client = client(
            answers = arrayOf(
                "CreatePullPointSubscription" to "<CreatePullPointSubscriptionResponse><SubscriptionReference>" +
                    "<Address>http://10.0.0.5/subscription/1</Address></SubscriptionReference></CreatePullPointSubscriptionResponse>",
                "PullMessages" to aPerson,
                "Unsubscribe" to "<UnsubscribeResponse/>",
            ),
        )

        withContext(Dispatchers.Default) { client.detections(device, null).first() }

        assertTrue("PullMessagesRequest</a:Action><a:To s:mustUnderstand=\"1\" xmlns:a=\"http://www.w3.org/2005/08/addressing\">http://10.0.0.5/subscription/1</a:To></s:Header>" in sent.first { "<PullMessages " in it })
    }

    @Test
    fun asksWhatACameraDetects() = runTest {
        val client = client(
            answers = arrayOf(
                "GetEventProperties" to "<GetEventPropertiesResponse><TopicSet><RuleEngine><MyRuleDetector>" +
                    "<PeopleDetect><MessageDescription/></PeopleDetect></MyRuleDetector></RuleEngine></TopicSet></GetEventPropertiesResponse>",
            ),
        )

        assertEquals(setOf(Detection.Person), client.detectionKinds(device, null))
    }

    @Test
    fun aRefusedMoveMakesTheNextOneReadTheCameraAgain() = runTest {
        var refuse = true
        val client = client(
            answers = arrayOf("ContinuousMove" to "<Moved/>"),
            refusing = { text -> ("ContinuousMove" in text && refuse).also { if (it) refuse = false } },
        )

        assertFails { client.move(device, "main", null, PtzVelocity(pan = 0.5f)) }
        client.move(device, "main", null, PtzVelocity(pan = 0.5f))

        // A camera whose clock moved refuses the old offset: its clock and services are read afresh.
        assertEquals(2, sent.count { "GetCapabilities" in it })
    }

    @Test
    fun aMoveThatGotNoAnswerKeepsWhatWasLearnt() = runTest {
        var away = true
        val client = client(
            answers = arrayOf("ContinuousMove" to "<Moved/>"),
            onRequest = { text -> if ("ContinuousMove" in text && away) { away = false; error("no answer") } },
        )

        assertFails { client.move(device, "main", null, PtzVelocity(pan = 0.5f)) }
        client.move(device, "main", null, PtzVelocity(pan = 0.5f))

        // Reading a camera that's away again would wait for it three times with every press.
        assertEquals(1, sent.count { "GetCapabilities" in it })
    }

    @Test
    fun theSnapshotUriIsAskedOnce() = runTest {
        val client = client(
            answers = arrayOf("GetSnapshotUri" to "<GetSnapshotUriResponse><MediaUri><Uri>http://10.0.0.5/still</Uri></MediaUri></GetSnapshotUriResponse>"),
        )

        repeat(3) { assertEquals("http://10.0.0.5/still", client.snapshotUri(device, "main", null)) }

        assertEquals(1, sent.count { "GetSnapshotUri" in it })
    }

    @Test
    fun aDeviceOnHttpsHasItsPictureFetchedOverHttps() = runTest {
        val secure = "https://10.0.0.5/onvif/device_service"
        val client = client(
            answers = arrayOf(
                "GetProfiles" to "<GetProfilesResponse>${profile("main")}</GetProfilesResponse>",
                "GetSnapshotUri" to "<GetSnapshotUriResponse><MediaUri><Uri>http://10.0.0.5/still</Uri></MediaUri></GetSnapshotUriResponse>",
            ),
        )

        assertEquals("https://10.0.0.5/still", client.snapshotUri(secure, "main", null))
        assertEquals("https://10.0.0.5/still", client.inspect(secure, null).profiles.single().snapshotUrl)
    }

    @Test
    fun asksForTheDeviceAndItsProfilesAtOnce() = runTest {
        val bothAsked = CompletableDeferred<Unit>()
        val urisAsked = CompletableDeferred<Unit>()
        val client = client(
            onRequest = { text ->
                suspend fun together(first: String, second: String, done: CompletableDeferred<Unit>) {
                    if (first in text || second in text) {
                        if (lock.withLock { sent.any { first in it } && sent.any { second in it } }) done.complete(Unit)
                        withTimeout(5.seconds) { done.await() }
                    }
                }
                together("GetDeviceInformation", "GetProfiles", bothAsked)
                together("GetStreamUri", "GetSnapshotUri", urisAsked)
            },
            answers = arrayOf(
                "GetDeviceInformation" to "<GetDeviceInformationResponse><Model>Dome</Model></GetDeviceInformationResponse>",
                "GetProfiles" to "<GetProfilesResponse>${profile("main")}</GetProfilesResponse>",
                "GetStreamUri" to "<GetStreamUriResponse><MediaUri><Uri>rtsp://10.0.0.5/live</Uri></MediaUri></GetStreamUriResponse>",
                "GetSnapshotUri" to "<GetSnapshotUriResponse><MediaUri><Uri>http://10.0.0.5/still</Uri></MediaUri></GetSnapshotUriResponse>",
            ),
        )

        val found = withContext(Dispatchers.Default) { client.inspect(device, null) }

        assertEquals("Dome", found.model)
        assertEquals("rtsp://10.0.0.5/live", found.profiles.single().rtspUrl)
        assertEquals("http://10.0.0.5/still", found.profiles.single().snapshotUrl)
    }
}
