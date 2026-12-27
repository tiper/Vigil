package io.github.tiper.vigil.data.onvif

import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.rtsp.wsSecurityDigest
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant

class OnvifTest {

    private fun epochSeconds(year: Int, month: Int, day: Int, hour: Int, minute: Int, second: Int) =
        LocalDateTime(year, month, day, hour, minute, second).toInstant(TimeZone.UTC).epochSeconds

    @Test
    fun formatsUtcTimestamps() {
        assertEquals("1970-01-01T00:00:00Z", OnvifSoapClient.timestamp(0))
        assertEquals("2026-11-02T08:05:09Z", OnvifSoapClient.timestamp(epochSeconds(2026, 11, 2, 8, 5, 9)))
        assertEquals("2024-02-29T23:59:59Z", OnvifSoapClient.timestamp(epochSeconds(2024, 2, 29, 23, 59, 59)))
        assertEquals(1_700_000_000L, epochSeconds(2023, 11, 14, 22, 13, 20))
    }

    @Test
    fun usernameTokenDigestFollowsWsSecurity() {
        val nonce = ByteArray(16) { it.toByte() }
        val created = epochSeconds(2026, 1, 1, 0, 0, 0)
        val token = OnvifSoapClient.usernameToken(Credentials("admin", "secret"), created, nonce)
        val expected = wsSecurityDigest(nonce, "2026-01-01T00:00:00Z", "secret")
        assertTrue(">$expected</Password>" in token)
        assertTrue("<Username>admin</Username>" in token)
        assertTrue(">${Base64.encode(nonce)}</Nonce>" in token)
    }

    @Test
    fun parsesNamespacedXmlByLocalName() {
        val xml = XmlElement.parse(
            """<env:Envelope xmlns:env="http://www.w3.org/2003/05/soap-envelope" xmlns:tt="http://www.onvif.org/ver10/schema">
              <env:Body><trt:GetStreamUriResponse xmlns:trt="http://www.onvif.org/ver10/media/wsdl">
                <trt:MediaUri><tt:Uri>rtsp://10.0.0.5:554/stream1?a=1&amp;b=2</tt:Uri></trt:MediaUri>
              </trt:GetStreamUriResponse></env:Body></env:Envelope>""",
        )
        val response = xml.child("Body")!!.children.single()
        assertEquals("GetStreamUriResponse", response.name)
        assertEquals("rtsp://10.0.0.5:554/stream1?a=1&b=2", response.path("MediaUri", "Uri")!!.text)
    }

    @Test
    fun parsesProbeMatches() {
        val devices = WsDiscovery.parse(
            """<s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope" xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery">
              <s:Body><d:ProbeMatches><d:ProbeMatch>
                <d:Scopes>onvif://www.onvif.org/type/video_encoder onvif://www.onvif.org/name/Front%20Door onvif://www.onvif.org/hardware/IPC_G5</d:Scopes>
                <d:XAddrs>http://[fe80::1]/onvif/device_service http://192.168.1.20/onvif/device_service</d:XAddrs>
              </d:ProbeMatch></d:ProbeMatches></s:Body></s:Envelope>""",
        )
        val device = devices.single()
        assertEquals("http://192.168.1.20/onvif/device_service", device.url)
        assertEquals("Front Door", device.name)
        assertEquals("IPC G5", device.hardware)
    }

    @Test
    fun rewritesAdvertisedHostToTheOneTheUserReached() {
        assertEquals(
            "rtsp://cam.example.com:554/live",
            OnvifClient.withHostOf("rtsp://192.168.1.20:554/live", "http://cam.example.com:8080/onvif/device_service", keepPort = true),
        )
        assertEquals(
            "http://cam.example.com:8080/onvif/media",
            OnvifClient.withHostOf("http://192.168.1.20/onvif/media", "http://cam.example.com:8080/onvif/device_service", keepPort = false),
        )
    }

    @Test
    fun aServiceOfADeviceOnHttpsIsAskedOverHttpsToo() {
        assertEquals(
            "https://192.0.2.5/onvif/media",
            OnvifClient.withHostOf("http://192.0.2.5/onvif/media", "https://192.0.2.5/onvif/device_service", keepPort = false),
        )
    }

    @Test
    fun aPictureOfADeviceOnHttpsIsFetchedOverHttpsToo() {
        val device = "https://cam.example.com:8443/onvif/device_service"
        assertEquals("https://cam.example.com:8443/still.jpg", OnvifClient.withHostOf("http://192.0.2.5/still.jpg", device, keepPort = true))
        assertEquals("https://cam.example.com:8443/still.jpg", OnvifClient.withHostOf("http://192.0.2.5:80/still.jpg", device, keepPort = true))
        // A picture already on HTTPS keeps its port, and RTSP streams are left as given.
        assertEquals("https://cam.example.com:9443/still.jpg", OnvifClient.withHostOf("https://192.0.2.5:9443/still.jpg", device, keepPort = true))
        assertEquals("rtsp://cam.example.com:554/live", OnvifClient.withHostOf("rtsp://192.0.2.5:554/live", device, keepPort = true))
        assertEquals("http://cam.example.com:8081/still.jpg", OnvifClient.withHostOf("http://192.0.2.5:8081/still.jpg", "http://cam.example.com:8080/onvif/device_service", keepPort = true))
    }

    @Test
    fun onlyWholeNumbersAreMotorSteps() {
        assertEquals(1300 to 350, OnvifClient.motorSteps(mapOf("x" to "1300", "y" to "350")))
        assertEquals(0 to 700, OnvifClient.motorSteps(mapOf("x" to "0", "y" to "700")))
        assertEquals(null, OnvifClient.motorSteps(mapOf("x" to "66.200000", "y" to "110.300000")))
        assertEquals(null, OnvifClient.motorSteps(mapOf("x" to "66.000000", "y" to "110.000000")))
        assertEquals(null, OnvifClient.motorSteps(mapOf("x" to "0.25", "y" to "-0.5")))
        assertEquals(null, OnvifClient.motorSteps(mapOf("x" to "1", "y" to "0")))
        assertEquals(null, OnvifClient.motorSteps(emptyMap()))
    }

    @Test
    fun readsPresets() {
        val response = XmlElement.parse(
            """<tptz:GetPresetsResponse xmlns:tptz="http://www.onvif.org/ver20/ptz/wsdl" xmlns:tt="http://www.onvif.org/ver10/schema">""" +
                """<tptz:Preset token="1"><tt:Name> Front door </tt:Name></tptz:Preset>""" +
                """<tptz:Preset token="2"><tt:Name></tt:Name></tptz:Preset>""" +
                """<tptz:Preset><tt:Name>No token</tt:Name></tptz:Preset>""" +
                "</tptz:GetPresetsResponse>",
        )
        assertEquals(listOf(PtzPreset("1", "Front door"), PtzPreset("2", "2")), OnvifClient.parsePresets(response))
    }

    @Test
    fun readsDetections() {
        fun notification(topic: String, data: String, operation: String = "Changed") = XmlElement.parse(
            """<wsnt:NotificationMessage xmlns:wsnt="http://docs.oasis-open.org/wsn/b-2" xmlns:tt="http://www.onvif.org/ver10/schema">""" +
                """<wsnt:Topic Dialect="http://www.onvif.org/ver10/tev/topicExpression/ConcreteSet">$topic</wsnt:Topic>""" +
                """<wsnt:Message><tt:Message UtcTime="2026-11-03T10:00:00Z" PropertyOperation="$operation">""" +
                """<tt:Source><tt:SimpleItem Name="VideoSourceConfigurationToken" Value="1"/></tt:Source>""" +
                """<tt:Data>$data</tt:Data></tt:Message></wsnt:Message></wsnt:NotificationMessage>""",
        )
        val on = """<tt:SimpleItem Name="IsMotion" Value="true"/>"""
        val off = """<tt:SimpleItem Name="IsMotion" Value="false"/>"""

        assertNotNull(OnvifClient.detection(notification("tns1:RuleEngine/CellMotionDetector/Motion", on)))
        assertNotNull(OnvifClient.detection(notification("tns1:VideoSource/MotionAlarm", """<tt:SimpleItem Name="State" Value="1"/>""")))
        assertNotNull(OnvifClient.detection(notification("tns1:RuleEngine/LineDetector/Crossed", """<tt:SimpleItem Name="ObjectId" Value="7"/>""")))
        assertNotNull(OnvifClient.detection(notification("tns1:RuleEngine/MyRuleDetector/PeopleDetect", """<tt:SimpleItem Name="State" Value="true"/>""")))
        assertEquals(Detection.Motion, OnvifClient.detection(notification("tns1:RuleEngine/CellMotionDetector/Motion", on)))
        assertEquals(Detection.Person, OnvifClient.detection(notification("tns1:RuleEngine/MyRuleDetector/PeopleDetect", on)))
        assertEquals(Detection.Vehicle, OnvifClient.detection(notification("tns1:RuleEngine/MyRuleDetector/Vehicle", on)))
        assertEquals(Detection.Animal, OnvifClient.detection(notification("tns1:RuleEngine/MyRuleDetector/DogCat", on)))
        assertEquals(Detection.Line, OnvifClient.detection(notification("tns1:RuleEngine/LineDetector/Crossed", on)))
        assertEquals(
            Detection.Person,
            OnvifClient.detection(notification("tns1:RuleEngine/CellMotionDetector/Motion", on + """<tt:SimpleItem Name="ClassTypes" Value="Human"/>""")),
            "what was seen, in the data",
        )
        assertEquals(
            Detection.Vehicle,
            OnvifClient.detection(
                notification(
                    "tns1:RuleEngine/TPSmartEventDetector/TPSmartEvent",
                    """<tt:SimpleItem Name="IsPeople" Value="false"/><tt:SimpleItem Name="IsVehicle" Value="true"/>""",
                ),
            ),
            "what was seen, in the name of what turned on",
        )
        assertNull(OnvifClient.detection(notification("tns1:RuleEngine/CellMotionDetector/Motion", off)), "motion stopping")
        assertNull(OnvifClient.detection(notification("tns1:RuleEngine/CellMotionDetector/Motion", on, "Initialized")), "state at subscription")
        assertNull(OnvifClient.detection(notification("tns1:VideoSource/GlobalSceneChange/ImagingService", on)), "not a detection")
    }

    @Test
    fun readsTheKindsOfDetectionACameraReports() {
        fun properties(topics: String) = XmlElement.parse(
            """<tev:GetEventPropertiesResponse xmlns:tev="http://www.onvif.org/ver10/events/wsdl" xmlns:wstop="http://docs.oasis-open.org/wsn/t-1" """ +
                """xmlns:tns1="http://www.onvif.org/ver10/topics" xmlns:tt="http://www.onvif.org/ver10/schema">""" +
                "<tev:TopicNamespaceLocation>http://www.onvif.org/onvif/ver10/topics/topicns.xml</tev:TopicNamespaceLocation>" +
                "<wstop:TopicSet>$topics</wstop:TopicSet></tev:GetEventPropertiesResponse>",
        )
        fun topic(name: String, data: String) = """<$name wstop:topic="true"><tt:MessageDescription IsProperty="true">""" +
            """<tt:Source><tt:SimpleItemDescription Name="VideoSourceConfigurationToken" Type="tt:ReferenceToken"/></tt:Source>""" +
            """<tt:Data><tt:SimpleItemDescription Name="$data" Type="xsd:boolean"/></tt:Data></tt:MessageDescription></$name>"""
        val motion = "<tns1:RuleEngine><CellMotionDetector>${topic("Motion", "IsMotion")}</CellMotionDetector></tns1:RuleEngine>"

        assertEquals(setOf(Detection.Motion), OnvifClient.detectionKinds(properties(motion)))
        assertEquals(
            setOf(Detection.Motion, Detection.Person, Detection.Vehicle, Detection.Line),
            OnvifClient.detectionKinds(
                properties(
                    "<tns1:RuleEngine><CellMotionDetector>${topic("Motion", "IsMotion")}</CellMotionDetector>" +
                        "<MyRuleDetector>${topic("PeopleDetect", "State")}${topic("VehicleDetect", "State")}</MyRuleDetector>" +
                        "<LineDetector>${topic("Crossed", "ObjectId")}</LineDetector></tns1:RuleEngine>" +
                        "<tns1:Device><Trigger>${topic("DigitalInput", "LogicalState")}</Trigger></tns1:Device>",
                ),
            ),
        )
        assertEquals(
            setOf(Detection.Vehicle, Detection.Animal),
            OnvifClient.detectionKinds(
                properties(
                    "<tns1:RuleEngine><TPSmartEventDetector><TPSmartEvent wstop:topic=\"true\"><tt:MessageDescription><tt:Data>" +
                        """<tt:SimpleItemDescription Name="IsVehicle" Type="xsd:boolean"/><tt:SimpleItemDescription Name="IsPet" Type="xsd:boolean"/>""" +
                        "</tt:Data></tt:MessageDescription></TPSmartEvent></TPSmartEventDetector></tns1:RuleEngine>",
                ),
            ),
            "what it can see, in the names of what turns on",
        )
        assertEquals(emptySet(), OnvifClient.detectionKinds(properties("<tns1:Device><Trigger>${topic("DigitalInput", "LogicalState")}</Trigger></tns1:Device>")))
    }

    @Test
    fun writesAnElementBackWithItsNamespaces() {
        val element = XmlElement.parse(
            """<wsa:ReferenceParameters xmlns:wsa="http://www.w3.org/2005/08/addressing" xmlns:dom0="http://www.axis.com/2009/event">""" +
                """<dom0:SubscriptionId kind="a&amp;b">7 &lt; 8<Plain/></dom0:SubscriptionId></wsa:ReferenceParameters>""",
        ).children.single()
        assertEquals(
            """<SubscriptionId xmlns="http://www.axis.com/2009/event" kind="a&amp;b" extra="1">7 &lt; 8<Plain xmlns=""/></SubscriptionId>""",
            element.toXml(""" extra="1""""),
        )
    }
}
