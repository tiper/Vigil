package io.github.tiper.vigil.rtsp.server

import io.github.tiper.vigil.rtsp.wsSecurityDigest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest

class OnvifResponderTest {
    private val responder = OnvifResponder(
        username = "viewer",
        password = "secret",
        uuid = "1234-5678",
        name = "Kitchen phone",
        streamUrl = { host -> "rtsp://$host:8554/camera" },
        servicePort = 8080,
        picture = { picture },
        now = { OnvifTime(2026, 11, 14, 9, 30, 5) },
    )

    private var picture = OnvifPicture(1280, 720, 24)

    private fun probe(types: String? = "dn:NetworkVideoTransmitter", id: String = "urn:uuid:aaa", namespaces: String = ONVIF_PREFIXES) =
        """<?xml version="1.0"?><e:Envelope xmlns:e="http://www.w3.org/2003/05/soap-envelope"
           xmlns:w="http://schemas.xmlsoap.org/ws/2004/08/addressing" $namespaces
           xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery">
           <e:Header><w:MessageID>$id</w:MessageID></e:Header>
           <e:Body><d:Probe>${types?.let { "<d:Types>$it</d:Types>" } ?: ""}</d:Probe></e:Body></e:Envelope>"""

    /**
     * What a client sends once it has read the clock.
     *
     * @param nonceText the nonce as written, which is normally the padded base64 of the nonce.
     */
    private fun signedIn(
        call: String,
        password: String = "secret",
        inner: String = "",
        nonce: ByteArray = byteArrayOf(1, 2, 3, 4),
        nonceText: String = Base64.encode(nonce),
    ): String {
        val created = "2026-11-14T09:30:05Z"
        val digest = wsSecurityDigest(nonce, created, password)
        return """<?xml version="1.0"?><s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope">
           <s:Header><Security><UsernameToken><Username>viewer</Username>
           <Password Type="PasswordDigest">$digest</Password>
           <Nonce>$nonceText</Nonce><Created>$created</Created>
           </UsernameToken></Security></s:Header>
           <s:Body><$call xmlns="http://www.onvif.org/ver10/device/wsdl">$inner</$call></s:Body></s:Envelope>"""
    }

    /** A call without a sign-in, as a recorder sends one before it has asked for the clock. */
    private fun unsigned(call: String, inner: String = "") =
        """<?xml version="1.0"?><s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope">
           <s:Body><$call xmlns="http://www.onvif.org/ver10/device/wsdl">$inner</$call></s:Body></s:Envelope>"""

    @Test
    fun answersAProbeForCamerasWithItsOwnAddress() {
        val match = responder.probeMatch(probe(), "10.0.0.9")
        assertTrue(match != null && "ProbeMatches" in match, "no match: $match")
        assertTrue("<d:XAddrs>http://10.0.0.9:8080/onvif/device_service</d:XAddrs>" in match)
        assertTrue("urn:uuid:1234-5678" in match)
        assertTrue("dn:NetworkVideoTransmitter" in match)
        // The client pairs the reply with its question.
        assertTrue("<w:RelatesTo>urn:uuid:aaa</w:RelatesTo>" in match)
    }

    @Test
    fun answersAProbeThatAsksForEverything() {
        assertTrue(responder.probeMatch(probe(types = null), "10.0.0.9") != null)
    }

    @Test
    fun ignoresAProbeForSomethingElse() {
        assertNull(responder.probeMatch(probe(types = "tdn:NetworkVideoDisplay"), "10.0.0.9"))
        assertNull(responder.probeMatch("hello", "10.0.0.9"))
    }

    @Test
    fun givesTheClockWithoutSigningIn() = runTest {
        val answer = responder.answer("""<s:Body><GetSystemDateAndTime/></s:Body>""", "10.0.0.9")
        assertEquals(200, answer.status)
        assertTrue("<tt:Hour>9</tt:Hour>" in answer.body, answer.body)
        assertTrue("<tt:Year>2026</tt:Year>" in answer.body)
    }

    @Test
    fun turnsAwayAnythingElseUnsigned() = runTest {
        val answer = responder.answer("""<s:Body><GetProfiles/></s:Body>""", "10.0.0.9")
        assertEquals(401, answer.status)
        assertTrue("NotAuthorized" in answer.body)
    }

    @Test
    fun turnsAwayTheWrongPassword() = runTest {
        val answer = responder.answer(signedIn("GetProfiles", password = "wrong"), "10.0.0.9")
        assertEquals(401, answer.status)
    }

    @Test
    fun handsOutTheStreamAddressOnTheAddressTheClientUsed() = runTest {
        val answer = responder.answer(signedIn("GetStreamUri"), "192.168.1.7")
        assertEquals(200, answer.status)
        assertTrue("<tt:Uri>rtsp://192.168.1.7:8554/camera</tt:Uri>" in answer.body, answer.body)
    }

    @Test
    fun reportsThePictureTheCameraIsActuallySending() = runTest {
        assertTrue("<tt:Width>1280</tt:Width>" in responder.answer(signedIn("GetProfiles"), "10.0.0.9").body)
        // A viewer can change it mid-stream, and the next client to ask must be told the new one.
        picture = OnvifPicture(640, 480, 15)
        val answer = responder.answer(signedIn("GetProfiles"), "10.0.0.9").body
        assertTrue("<tt:Width>640</tt:Width>" in answer, answer)
        assertTrue("<tt:FrameRateLimit>15</tt:FrameRateLimit>" in answer)
        assertTrue("""width="640" height="480"""" in answer)
    }

    @Test
    fun describesOneProfileWithItsEncoder() = runTest {
        val answer = responder.answer(signedIn("GetProfiles"), "10.0.0.9")
        assertTrue("GetProfilesResponse" in answer.body)
        assertTrue("""token="Profile_1"""" in answer.body)
        assertTrue("<tt:Encoding>H264</tt:Encoding>" in answer.body)
        // GetProfile and GetProfiles must not be confused for one another.
        assertFalse("GetProfileResponse" in answer.body, answer.body)
    }

    @Test
    fun pointsCapabilitiesAtBothServices() = runTest {
        val answer = responder.answer(signedIn("GetCapabilities"), "10.0.0.9")
        assertTrue("http://10.0.0.9:8080/onvif/device_service" in answer.body)
        assertTrue("http://10.0.0.9:8080/onvif/media_service" in answer.body)
    }

    @Test
    fun faultsAtWhatItDoesNotDo() = runTest {
        val answer = responder.answer(signedIn("GetAudioOutputs"), "10.0.0.9")
        assertEquals(400, answer.status)
        assertTrue("ActionNotSupported" in answer.body)
    }

    @Test
    fun sendsTheWholeNameEvenWithSpacesOrMarkupInIt() {
        val named = OnvifResponder(
            username = "v",
            password = "p",
            uuid = "u",
            name = "Redmi 7A <Sala>",
            streamUrl = { "rtsp://x" },
            servicePort = 80,
            now = { OnvifTime(2026, 1, 1, 0, 0, 0) },
        )
        val match = named.probeMatch(probe(), "10.0.0.9")
        // Scopes are told apart by spaces, so the name's own are encoded.
        assertTrue(match != null && "onvif://www.onvif.org/name/Redmi%207A%20%3CSala%3E " in match, "$match")
        assertFalse("<Sala>" in match)
        assertTrue("onvif://www.onvif.org/hardware/Vigil" in match)
    }

    @Test
    fun pointsClientsAtItsEvents() = runTest {
        val services = responder.answer(signedIn("GetServices"), "10.0.0.9").body
        assertTrue("http://www.onvif.org/ver10/events/wsdl" in services, services)
        assertTrue("http://10.0.0.9:8080/onvif/event_service" in services)
        val capabilities = responder.answer(signedIn("GetCapabilities"), "10.0.0.9").body
        assertTrue("<tt:XAddr>http://10.0.0.9:8080/onvif/event_service</tt:XAddr>" in capabilities, capabilities)
    }

    @Test
    fun saysItCanTellWhenItHearsSomething() = runTest {
        val answer = responder.answer(signedIn("GetEventProperties"), "10.0.0.9").body
        assertTrue("<tns1:AudioAnalytics><Audio><DetectedSound" in answer, answer)
        assertTrue("MessageDescription" in answer)
        assertTrue("""Name="IsSoundDetected" Type="xs:boolean"""" in answer)
        assertTrue("""Name="Loudness" Type="xs:float"""" in answer)
    }

    @Test
    fun saysHowLoudASoundWas() = runTest {
        val at = subscribe()
        responder.heard(true, 14.4f)
        responder.heard(false)
        val pulled = responder.answer(signedIn("PullMessages", inner = "<Timeout>PT10S</Timeout><MessageLimit>32</MessageLimit>"), "10.0.0.9", at).body
        assertEquals(listOf("14"), Regex("""Name="Loudness" Value="(\w+)"""").findAll(pulled).map { it.groupValues[1] }.toList(), pulled)
    }

    @Test
    fun aSubscriberHearsWhatTheDeviceHears() = runTest {
        val at = subscribe()
        responder.heard(true)
        responder.heard(false)
        val pulled = responder.answer(signedIn("PullMessages", inner = "<Timeout>PT10S</Timeout><MessageLimit>32</MessageLimit>"), "10.0.0.9", at).body
        assertTrue("tns1:AudioAnalytics/Audio/DetectedSound</wsnt:Topic>" in pulled, pulled)
        val values = Regex("""Name="IsSoundDetected" Value="(\w+)"""").findAll(pulled).map { it.groupValues[1] }.toList()
        assertEquals(listOf("true", "false"), values)
    }

    @Test
    fun aPullWaitsForSomethingToHappen() = runTest {
        val at = subscribe()
        val pulled = async { responder.answer(signedIn("PullMessages", inner = "<Timeout>PT10S</Timeout>"), "10.0.0.9", at).body }
        delay(3.seconds)
        assertFalse(pulled.isCompleted)
        responder.heard(true)
        assertTrue("""Value="true"""" in pulled.await())
    }

    @Test
    fun aQuietPullEndsWhenItAskedTo() = runTest {
        val at = subscribe()
        val pulled = responder.answer(signedIn("PullMessages", inner = "<Timeout>PT2S</Timeout>"), "10.0.0.9", at)
        assertEquals(200, pulled.status)
        assertFalse("NotificationMessage" in pulled.body)
        assertEquals(2_000, testScheduler.currentTime)
    }

    @Test
    fun onlyThoseSubscribedAreTold() = runTest {
        responder.heard(true)
        val at = subscribe()
        val pulled = responder.answer(signedIn("PullMessages", inner = "<Timeout>PT1S</Timeout>"), "10.0.0.9", at).body
        assertFalse("NotificationMessage" in pulled, pulled)
    }

    @Test
    fun anEndedSubscriptionIsNoLongerThere() = runTest {
        val at = subscribe()
        assertEquals(200, responder.answer(signedIn("Renew"), "10.0.0.9", at).status)
        assertEquals(200, responder.answer(signedIn("Unsubscribe"), "10.0.0.9", at).status)
        val pulled = responder.answer(signedIn("PullMessages"), "10.0.0.9", at)
        assertEquals(400, pulled.status)
        // Nor can one be reached without signing in.
        assertEquals(401, responder.answer("<s:Body><PullMessages/></s:Body>", "10.0.0.9", subscribe()).status)
    }

    @Test
    fun listensOnlyWhileSomeoneIsSubscribed() = runTest {
        // The microphone follows this: nobody subscribed, nobody to tell.
        assertFalse(responder.isSubscribed)
        val at = subscribe()
        assertTrue(responder.isSubscribed)
        responder.answer(signedIn("Unsubscribe"), "10.0.0.9", at)
        assertFalse(responder.isSubscribed)
    }

    @Test
    fun aDeviceThatCannotHearDoesNotOfferSounds() = runTest {
        val deaf = OnvifResponder(
            username = "viewer",
            password = "secret",
            uuid = "u",
            name = "Kitchen phone",
            streamUrl = { "rtsp://x" },
            servicePort = 8080,
            hears = false,
            now = { OnvifTime(2026, 1, 1, 0, 0, 0) },
        )
        val answer = deaf.answer(signedIn("GetEventProperties"), "10.0.0.9").body
        assertFalse("DetectedSound" in answer, answer)
        assertTrue("GetEventPropertiesResponse" in answer)
    }

    @Test
    fun answersAProbeForTheOnvifDeviceAlone() {
        val match = responder.probeMatch(probe(types = "tds:Device"), "10.0.0.9")
        assertTrue(match != null && "ProbeMatches" in match, "no match: $match")
        // Both types it is, with the prefix of the second declared, as real cameras answer.
        assertTrue("<d:Types>dn:NetworkVideoTransmitter tds:Device</d:Types>" in match, match)
        assertTrue("""xmlns:tds="http://www.onvif.org/ver10/device/wsdl"""" in match, match)
        assertTrue(responder.probeMatch(probe(types = "dn:NetworkVideoTransmitter tds:Device"), "10.0.0.9") != null)
    }

    @Test
    fun aDeviceOfAnotherKindIsNotThisOne() {
        // Printers and the like are probed for as devices too, in a namespace of their own.
        val printers = probe(types = "wsdp:Device", namespaces = """xmlns:wsdp="http://schemas.xmlsoap.org/ws/2006/02/devprof"""")
        assertNull(responder.probeMatch(printers, "10.0.0.9"))
        // A probe wants every type it names, and this isn't a display.
        assertNull(responder.probeMatch(probe(types = "dn:NetworkVideoTransmitter tdn:NetworkVideoDisplay"), "10.0.0.9"))
    }

    @Test
    fun saysItIsAProfileSCamera() {
        val match = responder.probeMatch(probe(), "10.0.0.9")
        assertTrue(match != null && "onvif://www.onvif.org/Profile/S" in match, "$match")
        assertTrue("onvif://www.onvif.org/Profile/Streaming" in match)
    }

    @Test
    fun everyReplyHasItsOwnMessageId() {
        val ids = List(2) { responder.probeMatch(probe(), "10.0.0.9")!! }
            .map { Regex("<w:MessageID>(.+?)</w:MessageID>").find(it)!!.groupValues[1] }
        assertTrue(ids[0] != ids[1], "$ids")
        assertFalse("urn:uuid:1234-5678" in ids, "the message ID is the device's own: $ids")
    }

    @Test
    fun saysHelloWithWhereToFindIt() {
        val hello = responder.hello("10.0.0.9")
        assertTrue("<d:Hello>" in hello, hello)
        assertTrue("<w:Action>http://schemas.xmlsoap.org/ws/2005/04/discovery/Hello</w:Action>" in hello)
        assertTrue("<w:To>urn:schemas-xmlsoap-org:ws:2005:04:discovery</w:To>" in hello)
        assertTrue("<w:Address>urn:uuid:1234-5678</w:Address>" in hello)
        assertTrue("<d:XAddrs>http://10.0.0.9:8080/onvif/device_service</d:XAddrs>" in hello)
        assertTrue("dn:NetworkVideoTransmitter tds:Device" in hello)
    }

    @Test
    fun saysByeAfterHelloInOrder() {
        val hello = responder.hello("10.0.0.9")
        val bye = responder.bye()
        assertTrue("<d:Bye><w:EndpointReference><w:Address>urn:uuid:1234-5678</w:Address>" in bye, bye)
        val number = Regex("""MessageNumber="(\d+)"""")
        assertTrue(number.find(bye)!!.groupValues[1].toInt() > number.find(hello)!!.groupValues[1].toInt())
        assertFalse("XAddrs" in bye)
    }

    @Test
    fun takesANonceWithoutPadding() = runTest {
        // Four bytes are "AQIDBA==" in base64; some clients leave the "==" off.
        val answer = responder.answer(signedIn("GetProfiles", nonceText = "AQIDBA"), "10.0.0.9")
        assertEquals(200, answer.status, answer.body)
    }

    @Test
    fun takesANonceBrokenAcrossLines() = runTest {
        val nonce = ByteArray(48) { it.toByte() }
        val wrapped = Base64.encode(nonce).chunked(20).joinToString("\r\n")
        assertEquals(200, responder.answer(signedIn("GetProfiles", nonce = nonce, nonceText = wrapped), "10.0.0.9").status)
    }

    @Test
    fun aNonceThatIsNotBase64IsAWrongSignInNotACrash() = runTest {
        val answer = responder.answer(signedIn("GetProfiles", nonceText = "not*base64!"), "10.0.0.9")
        assertEquals(401, answer.status)
        assertTrue("NotAuthorized" in answer.body)
        // And the next client is answered as ever.
        assertEquals(200, responder.answer(signedIn("GetProfiles"), "10.0.0.9").status)
    }

    @Test
    fun answersWhatClientsAskBeforeSigningIn() = runTest {
        for (call in listOf("GetSystemDateAndTime", "GetServices", "GetCapabilities", "GetServiceCapabilities", "GetHostname")) {
            val answer = responder.answer(unsigned(call), "10.0.0.9")
            assertEquals(200, answer.status, "$call: ${answer.body}")
            assertTrue("${call}Response" in answer.body, "$call: ${answer.body}")
        }
    }

    @Test
    fun anythingAboutThePictureOrThatChangesSomethingNeedsASignIn() = runTest {
        val signed = listOf(
            "SetSystemDateAndTime", "GetDeviceInformation", "GetScopes", "GetNetworkInterfaces",
            "GetVideoSources", "GetVideoSourceConfiguration", "GetVideoSourceConfigurations",
            "GetVideoEncoderConfiguration", "GetVideoEncoderConfigurations", "GetVideoEncoderConfigurationOptions",
            "GetOSDs", "GetOSDOptions", "GetProfiles", "GetProfile", "GetStreamUri", "GetEventProperties",
        )
        for (call in signed) {
            assertEquals(401, responder.answer(unsigned(call), "10.0.0.9").status, call)
            val answer = responder.answer(signedIn(call), "10.0.0.9")
            assertEquals(200, answer.status, "$call: ${answer.body}")
            assertTrue("${call}Response" in answer.body, "$call: ${answer.body}")
        }
    }

    @Test
    fun takesTheRecordersTimeAndKeepsItsOwn() = runTest {
        val set = signedIn(
            "SetSystemDateAndTime",
            inner = "<DateTimeType>Manual</DateTimeType><DaylightSavings>false</DaylightSavings>" +
                "<TimeZone><TZ>CST-8:00:00</TZ></TimeZone><UTCDateTime><Date><Year>2001</Year><Month>1</Month><Day>1</Day></Date>" +
                "<Time><Hour>0</Hour><Minute>0</Minute><Second>0</Second></Time></UTCDateTime>",
        )
        val answer = responder.answer(set, "10.0.0.9")
        assertEquals(200, answer.status, answer.body)
        assertTrue("<tds:SetSystemDateAndTimeResponse/>" in answer.body)
        // Not GetSystemDateAndTime's answer, though its name ends the same.
        assertFalse("SystemDateAndTime>" in answer.body, answer.body)
        assertTrue("<tt:Year>2026</tt:Year>" in responder.answer(unsigned("GetSystemDateAndTime"), "10.0.0.9").body)
    }

    @Test
    fun describesTheEncoderAsItReallyIs() = runTest {
        picture = OnvifPicture(1280, 720, 24, bitRate = 2_000_000, keyframeInterval = 48, h264Profile = "High")
        val configuration = responder.answer(signedIn("GetVideoEncoderConfiguration", inner = "<ConfigurationToken>VideoEncoder</ConfigurationToken>"), "10.0.0.9").body
        assertTrue("<trt:GetVideoEncoderConfigurationResponse><trt:Configuration token=\"VideoEncoder\">" in configuration, configuration)
        assertTrue("<tt:Width>1280</tt:Width><tt:Height>720</tt:Height>" in configuration)
        assertTrue("<tt:FrameRateLimit>24</tt:FrameRateLimit>" in configuration)
        assertTrue("<tt:BitrateLimit>2000</tt:BitrateLimit>" in configuration)
        assertTrue("<tt:GovLength>48</tt:GovLength><tt:H264Profile>High</tt:H264Profile>" in configuration)
        // Required by the schema; strict parsers turn a camera away without them.
        assertTrue("<tt:Multicast>" in configuration && "<tt:SessionTimeout>PT60S</tt:SessionTimeout>" in configuration)
        // The one with the longer name is another call.
        assertFalse("ConfigurationsResponse" in configuration || "Options" in configuration, configuration)

        val all = responder.answer(signedIn("GetVideoEncoderConfigurations"), "10.0.0.9").body
        assertTrue("<trt:GetVideoEncoderConfigurationsResponse><trt:Configurations token=\"VideoEncoder\">" in all, all)
        // The same as in the profile, so a recorder sees one encoder however it asks.
        val profile = responder.answer(signedIn("GetProfiles"), "10.0.0.9").body
        assertTrue("<tt:BitrateLimit>2000</tt:BitrateLimit>" in profile && "<tt:H264Profile>High</tt:H264Profile>" in profile, profile)
    }

    @Test
    fun offersOnlyWhatItIsSending() = runTest {
        picture = OnvifPicture(1280, 720, 24, bitRate = 2_000_000, keyframeInterval = 48, h264Profile = "Baseline")
        val options = responder.answer(signedIn("GetVideoEncoderConfigurationOptions", inner = "<ProfileToken>Profile_1</ProfileToken>"), "10.0.0.9").body
        assertTrue("<trt:GetVideoEncoderConfigurationOptionsResponse><trt:Options>" in options, options)
        assertTrue("<tt:ResolutionsAvailable><tt:Width>1280</tt:Width><tt:Height>720</tt:Height></tt:ResolutionsAvailable>" in options)
        assertEquals(1, Regex("<tt:H264>").findAll(options.substringBefore("<tt:Extension>")).count())
        assertTrue("<tt:FrameRateRange><tt:Min>24</tt:Min><tt:Max>24</tt:Max></tt:FrameRateRange>" in options)
        assertTrue("<tt:GovLengthRange><tt:Min>48</tt:Min><tt:Max>48</tt:Max></tt:GovLengthRange>" in options)
        assertTrue("<tt:H264ProfilesSupported>Baseline</tt:H264ProfilesSupported>" in options)
        assertTrue("<tt:BitrateRange><tt:Min>2000</tt:Min><tt:Max>2000</tt:Max></tt:BitrateRange>" in options)
        assertTrue("<tt:QualityRange>" in options)
    }

    @Test
    fun describesItsOneVideoSource() = runTest {
        val one = responder.answer(signedIn("GetVideoSourceConfiguration"), "10.0.0.9").body
        assertTrue("""<trt:Configuration token="VideoSource">""" in one, one)
        assertTrue("""width="1280" height="720"""" in one)
        val all = responder.answer(signedIn("GetVideoSourceConfigurations"), "10.0.0.9").body
        assertTrue("""<trt:Configurations token="VideoSource">""" in all, all)
    }

    @Test
    fun drawsNothingOverThePicture() = runTest {
        assertTrue("<trt:GetOSDsResponse/>" in responder.answer(signedIn("GetOSDs"), "10.0.0.9").body)
        val options = responder.answer(signedIn("GetOSDOptions"), "10.0.0.9").body
        assertTrue("""<tt:MaximumNumberOfOSDs Total="0"/>""" in options, options)
        // Not mistaken for the call whose name it starts with.
        assertFalse("GetOSDsResponse" in options)
    }

    @Test
    fun saysWhatEachServiceCanDoWhereItIsAsked() = runTest {
        val device = responder.answer(unsigned("GetServiceCapabilities"), "10.0.0.9").body
        assertTrue("<tds:GetServiceCapabilitiesResponse><tds:Capabilities>" in device, device)
        assertTrue("""UsernameToken="true"""" in device)
        val media = responder.answer(unsigned("GetServiceCapabilities"), "10.0.0.9", MEDIA_SERVICE_PATH).body
        assertTrue("<trt:GetServiceCapabilitiesResponse><trt:Capabilities" in media, media)
        // This one was made without stills.
        assertTrue("""SnapshotUri="false"""" in media, media)
        val events = responder.answer(unsigned("GetServiceCapabilities"), "10.0.0.9", EVENTS_SERVICE_PATH).body
        assertTrue("""<tev:Capabilities WSSubscriptionPolicySupport="false" WSPullPointSupport="true"""" in events, events)
    }

    @Test
    fun listsWhatEachServiceCanDoOnlyWhenAsked() = runTest {
        val plain = responder.answer(unsigned("GetServices", "<IncludeCapability>false</IncludeCapability>"), "10.0.0.9").body
        assertFalse("<tds:Capabilities>" in plain, plain)
        val full = responder.answer(unsigned("GetServices", "<IncludeCapability>true</IncludeCapability>"), "10.0.0.9").body
        assertTrue("<tds:Capabilities><tds:Capabilities>" in full, full)
        assertTrue("<tds:Capabilities><trt:Capabilities" in full)
        assertTrue("<tds:Capabilities><tev:Capabilities" in full)
    }

    @Test
    fun namesItselfAsAHost() = runTest {
        val answer = responder.answer(unsigned("GetHostname"), "10.0.0.9").body
        assertTrue("<tt:Name>kitchen-phone</tt:Name>" in answer, answer)
    }

    @Test
    fun describesTheNetworkTheClientReachedItOn() = runTest {
        val answer = responder.answer(signedIn("GetNetworkInterfaces"), "192.168.1.7").body
        assertTrue("<tt:Address>192.168.1.7</tt:Address>" in answer, answer)
        assertTrue("<tt:PrefixLength>24</tt:PrefixLength>" in answer)
        val address = Regex("<tt:HwAddress>(.+?)</tt:HwAddress>").find(answer)!!.groupValues[1]
        // Locally administered, and the same every time for the same device.
        assertTrue(Regex("02(:[0-9a-f]{2}){5}").matches(address), address)
        assertTrue(address in responder.answer(signedIn("GetNetworkInterfaces"), "192.168.1.7").body)
    }

    /**
     * What a Hikvision DVR sent go2rtc while adding it (go2rtc issue 1299): the clock first, then the
     * services, the profiles and the encoder, three ways. Every step must answer, or the recorder
     * shows the camera as "Offline (Parameter Error)".
     */
    @Test
    fun answersEverythingAHikvisionRecorderAsksWhileAddingACamera() = runTest {
        val steps = listOf(
            "SetSystemDateAndTime" to "<DateTimeType>Manual</DateTimeType><DaylightSavings>false</DaylightSavings>",
            "GetServices" to "<IncludeCapability>false</IncludeCapability>",
            "GetProfiles" to "",
            "GetVideoEncoderConfigurationOptions" to "<ProfileToken>Profile_1</ProfileToken>",
            "GetVideoEncoderConfiguration" to "<ConfigurationToken>VideoEncoder</ConfigurationToken>",
            "GetVideoEncoderConfiguration" to "<ConfigurationToken>VideoEncoder</ConfigurationToken>",
            "GetOSDOptions" to "<ConfigurationToken>VideoSource</ConfigurationToken>",
            "GetStreamUri" to "<StreamSetup><Stream>RTP-Unicast</Stream><Transport><Protocol>RTSP</Protocol></Transport></StreamSetup><ProfileToken>Profile_1</ProfileToken>",
        )
        for ((call, inner) in steps) {
            val answer = responder.answer(signedIn(call, inner = inner), "10.0.0.9")
            assertEquals(200, answer.status, "$call: ${answer.body}")
            assertTrue("${call}Response" in answer.body, "$call: ${answer.body}")
        }
        val stream = responder.answer(signedIn("GetStreamUri"), "10.0.0.9").body
        assertTrue("<tt:Uri>rtsp://10.0.0.9:8554/camera</tt:Uri>" in stream)
    }

    @Test
    fun namesTheProfileTheEncoderReallyUses() {
        // A sequence parameter set begins with its NAL header, then profile_idc.
        assertEquals("Baseline", h264ProfileName(byteArrayOf(0x67, 66, 0xC0.toByte(), 31)))
        assertEquals("Main", h264ProfileName(byteArrayOf(0x67, 77, 0x40, 31)))
        assertEquals("High", h264ProfileName(byteArrayOf(0x67, 100, 0, 40)))
        assertNull(h264ProfileName(byteArrayOf(0x67)))
        assertNull(h264ProfileName(byteArrayOf(0x67, 1, 0, 0)))
    }

    /** Subscribes, as Vigil does, and gives the path of the subscription's own address. */
    private suspend fun subscribe(): String {
        val answer = responder.answer(signedIn("CreatePullPointSubscription"), "10.0.0.9").body
        val address = Regex("<wsa5:Address>(.+?)</wsa5:Address>").find(answer)?.groupValues?.get(1)
        assertTrue(address != null && address.startsWith("http://10.0.0.9:8080/onvif/subscription/"), answer)
        return address.removePrefix("http://10.0.0.9:8080")
    }

    private companion object {
        /** The prefixes ONVIF clients declare in a probe. */
        const val ONVIF_PREFIXES = """xmlns:dn="http://www.onvif.org/ver10/network/wsdl" xmlns:tds="http://www.onvif.org/ver10/device/wsdl""""
    }
}
