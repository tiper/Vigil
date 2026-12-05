package io.github.tiper.vigil.rtsp.server

import io.github.tiper.vigil.rtsp.Sha1
import io.github.tiper.vigil.rtsp.wsSecurityDigest
import kotlin.io.encoding.Base64
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Makes the device look like an ONVIF camera, so that recorders which only know ONVIF can add it.
 *
 * Vigil's own search finds the device camera over mDNS, but NVRs and door panels — Hikvision's
 * above all — don't browse mDNS: they send a WS-Discovery probe and then ask the device a handful
 * of SOAP questions. Answering those is all it takes to appear in their "add camera" list; the
 * video itself still comes from [RtspServer].
 *
 * Nothing here is a full ONVIF implementation. It answers what a Profile S client asks before it
 * will accept a camera, and the pull-point events through which it says what it [heard], and
 * faults politely at everything else.
 *
 * @param username what the viewer must sign in as, the same as [RtspServer]'s.
 * @param uuid this device's ONVIF identity, stable across restarts so a recorder keeps recognising it.
 * @param name what the device calls itself, shown in the recorder's list.
 * @param streamUrl the RTSP address to hand out, for the address the client reached us on.
 * @param servicePort where [answer] is being served, which goes in the probe's reply.
 * @param picture what the camera is sending right now, asked each time because a viewer can change it.
 * @param stillUrl where a single JPEG of what the camera sees can be fetched, or `null` for a
 * device that can't make one: many recorders want this as well as the stream, and some only this.
 * @param hears whether the device can hear at all, to say it reports sounds only then.
 * @param prefixLength how long the network prefix is of the address a client reached us on, when known.
 * @param now the time, as ONVIF writes it; tests pass their own.
 * @param clock the time events and subscriptions are stamped with; tests pass their own.
 */
@OptIn(ExperimentalTime::class, ExperimentalUuidApi::class)
class OnvifResponder(
    private val username: String,
    private val password: String,
    private val uuid: String,
    private val name: String,
    private val streamUrl: (host: String) -> String,
    private val servicePort: Int,
    private val picture: () -> OnvifPicture = { OnvifPicture(1920, 1080, 30) },
    private val stillUrl: ((host: String) -> String)? = null,
    private val hears: Boolean = true,
    private val prefixLength: (host: String) -> Int? = { null },
    private val now: () -> OnvifTime,
    private val clock: () -> Instant = { Clock.System.now() },
) {

    /** Who is waiting to hear what the device hears, by the last part of their address. */
    private val subscriptions = MutableStateFlow<Map<String, Subscription>>(emptyMap())

    private class Subscription(var until: TimeMark) {
        /** What's happened that they haven't pulled yet; a subscriber that never pulls only keeps the latest. */
        val pending = Channel<String>(PENDING, BufferOverflow.DROP_OLDEST)
    }

    /** Whether anyone is waiting to hear what the device hears: subscriptions lapse unless renewed, so this is asked again. */
    val isSubscribed: Boolean get() = subscriptions.value.values.any { it.until.hasNotPassedNow() }

    /**
     * Tells every subscriber that the device started hearing something, or stopped: ONVIF's
     * DetectedSound, true and then false, as a camera that detects sound sends it. A sound is told
     * again, still true, each time it grows louder: [loudness], how far in decibels it stands above
     * the room, lets each viewer alert only on sounds as loud as it cares about.
     */
    fun heard(sound: Boolean, loudness: Float? = null) {
        val message = notification(sound, loudness)
        subscriptions.value.values.forEach { it.pending.trySend(message) }
    }

    /** What to send back, and whether the client is allowed it. */
    class Answer(val body: String, val status: Int = 200)

    /**
     * A reply to a WS-Discovery probe, or `null` for a probe that isn't looking for cameras — or
     * isn't a probe at all, since anything on the network can send to the discovery address.
     */
    fun probeMatch(probe: String, host: String): String? {
        if (!probe.contains("Probe")) return null
        // A probe either names the types it wants or asks for everything; only the first can exclude
        // us, and only by naming one this isn't. Some recorders ask for the ONVIF device on its own.
        val types = tag(probe, "Types")
        if (types != null && types.isNotBlank() && !types.split(WHITESPACE).filter { it.isNotEmpty() }.all { isOurType(it, probe) }) return null
        val relatesTo = tag(probe, "MessageID")?.let { "<w:RelatesTo>${escape(it)}</w:RelatesTo>" } ?: ""
        return discovery(
            "<w:To>$ANONYMOUS</w:To><w:Action>$DISCOVERY/ProbeMatches</w:Action>$relatesTo",
            "<d:ProbeMatches><d:ProbeMatch>${endpoint(host)}</d:ProbeMatch></d:ProbeMatches>",
        )
    }

    /**
     * What a device multicasts when it joins a network, for a client at [host]'s network: recorders
     * that listen for these see the camera without probing. It goes out again whenever the device
     * moves to another network.
     */
    fun hello(host: String): String = discovery(
        "<w:To>$DISCOVERY_URN</w:To><w:Action>$DISCOVERY/Hello</w:Action>${appSequence()}",
        "<d:Hello>${endpoint(host)}</d:Hello>",
    )

    /** What a device multicasts as it leaves, so that recorders stop listing it at once. */
    fun bye(): String = discovery(
        "<w:To>$DISCOVERY_URN</w:To><w:Action>$DISCOVERY/Bye</w:Action>${appSequence()}",
        "<d:Bye><w:EndpointReference><w:Address>urn:uuid:$uuid</w:Address></w:EndpointReference></d:Bye>",
    )

    /** Whether [type], a qualified name from a probe, is one this device is. */
    private fun isOurType(type: String, probe: String): Boolean {
        val prefix = type.substringBefore(':', "")
        return when (type.substringAfter(':')) {
            "NetworkVideoTransmitter" -> true
            // "Device" alone means many things; it's ONVIF's only in ONVIF's device namespace.
            "Device" -> namespaceOf(prefix, probe) == DEVICE_WSDL
            else -> false
        }
    }

    private fun namespaceOf(prefix: String, xml: String): String? {
        val attribute = if (prefix.isEmpty()) "xmlns" else "xmlns:${Regex.escape(prefix)}"
        return Regex("""$attribute\s*=\s*["']([^"']*)["']""").find(xml)?.groupValues?.get(1)
    }

    /** Who this is and where to reach it, as every discovery message but Bye says it. */
    private fun endpoint(host: String) =
        "<w:EndpointReference><w:Address>urn:uuid:$uuid</w:Address></w:EndpointReference>" +
            "<d:Types>dn:NetworkVideoTransmitter tds:Device</d:Types>" +
            "<d:Scopes>${scopes()}</d:Scopes>" +
            "<d:XAddrs>${deviceService(host)}</d:XAddrs>" +
            "<d:MetadataVersion>1</d:MetadataVersion>"

    /** Every message its own ID: clients drop one they think they've seen already. */
    private fun discovery(header: String, body: String) =
        """<?xml version="1.0" encoding="UTF-8"?>""" +
            """<e:Envelope xmlns:e="$SOAP" xmlns:w="$ADDRESSING" xmlns:d="$DISCOVERY" xmlns:dn="$NETWORK_WSDL" xmlns:tds="$DEVICE_WSDL">""" +
            "<e:Header><w:MessageID>urn:uuid:${Uuid.random()}</w:MessageID>$header</e:Header>" +
            "<e:Body>$body</e:Body></e:Envelope>"

    /** Which run of this device, and which of its announcements: lets a client put Hello and Bye in order. */
    private fun appSequence() =
        """<d:AppSequence InstanceId="$instance" MessageNumber="${announcements.updateAndGet { it + 1 }}"/>"""

    private val instance = clock().epochSeconds.coerceAtLeast(1)
    private val announcements = MutableStateFlow(0)

    /**
     * The answer to one SOAP call, for a client that reached this device at [host].
     *
     * Every call that says anything about the picture, or changes anything, has to be signed in.
     * The clock is read without, as ONVIF has clients do it first: the password digest is built
     * from the device's own time. So are what services there are and what they can do, which
     * clients ask before they sign in; recorders that got along with other servers expect that.
     */
    suspend fun answer(request: String, host: String, path: String = DEVICE_SERVICE_PATH): Answer {
        val call = actions.firstOrNull { it.isIn(request) }
            ?.takeUnless { it.name == "GetSnapshotUri" && stillUrl == null }
        val subscriptionCall = subscriptionActions.firstOrNull { it.isIn(request) }
        if (call == null && subscriptionCall == null) return fault("ter:ActionNotSupported", "This camera doesn't do that")
        if (call?.needsSignIn != false && !signedIn(request)) {
            return fault("ter:NotAuthorized", "Wrong user name or password", status = 401)
        }
        if (call != null) return Answer(envelope(call.reply(Asked(request, host, path))))
        val id = path.removePrefix(SUBSCRIPTION_PATH)
        val subscription = subscriptions.value[id].takeIf { path.startsWith(SUBSCRIPTION_PATH) && it != null && it.until.hasNotPassedNow() }
            ?: return fault("ter:InvalidArgVal", "No such subscription, or it ran out")
        return Answer(envelope(checkNotNull(subscriptionCall).reply(request, id, subscription)))
    }

    /** A new subscription, at its own address, which lasts [LIFETIME] unless renewed. Expired ones go, and the oldest past [MAX_SUBSCRIPTIONS]. */
    private fun subscribe(host: String): String {
        val id = Random.nextLong().toULong().toString(16)
        subscriptions.update { all ->
            val live = all.filterValues { it.until.hasNotPassedNow() }
            (live + (id to Subscription(TimeSource.Monotonic.markNow() + LIFETIME))).entries.toList().takeLast(MAX_SUBSCRIPTIONS).associate { it.toPair() }
        }
        val now = clock()
        return "<tev:CreatePullPointSubscriptionResponse><tev:SubscriptionReference>" +
            "<wsa5:Address>http://$host:$servicePort$SUBSCRIPTION_PATH$id</wsa5:Address></tev:SubscriptionReference>" +
            "<wsnt:CurrentTime>$now</wsnt:CurrentTime><wsnt:TerminationTime>${now + LIFETIME}</wsnt:TerminationTime>" +
            "</tev:CreatePullPointSubscriptionResponse>"
    }

    /** Waits for what the device hears, up to the time the subscriber asked for, as long polling does. */
    private suspend fun pull(request: String, subscription: Subscription): String {
        val wait = tag(request, "Timeout")?.let(::duration)?.coerceAtMost(MAX_PULL) ?: MAX_PULL
        val limit = tag(request, "MessageLimit")?.toIntOrNull()?.coerceAtLeast(1) ?: PENDING
        subscription.until = TimeSource.Monotonic.markNow() + LIFETIME
        val messages = buildList {
            withTimeoutOrNull(wait) { subscription.pending.receive() }?.let(::add)
            while (size < limit) add(subscription.pending.tryReceive().getOrNull() ?: break)
        }
        val now = clock()
        return "<tev:PullMessagesResponse><tev:CurrentTime>$now</tev:CurrentTime>" +
            "<tev:TerminationTime>${now + LIFETIME}</tev:TerminationTime>${messages.joinToString("")}</tev:PullMessagesResponse>"
    }

    private fun notification(sound: Boolean, loudness: Float?) =
        "<wsnt:NotificationMessage><wsnt:Topic Dialect=\"$TOPIC_DIALECT\">$SOUND_TOPIC</wsnt:Topic>" +
            "<wsnt:Message><tt:Message UtcTime=\"${clock()}\" PropertyOperation=\"Changed\">" +
            "<tt:Source><tt:SimpleItem Name=\"$SOUND_SOURCE\" Value=\"$AUDIO_SOURCE\"/></tt:Source>" +
            "<tt:Data><tt:SimpleItem Name=\"$SOUND_DATA\" Value=\"$sound\"/>" +
            (loudness?.let { "<tt:SimpleItem Name=\"$SOUND_LOUDNESS\" Value=\"${it.roundToInt()}\"/>" } ?: "") + "</tt:Data>" +
            "</tt:Message></wsnt:Message></wsnt:NotificationMessage>"

    /** The one thing this device reports, where it can hear: that it hears something, or no longer does. */
    private fun eventProperties() =
        "<tev:GetEventPropertiesResponse>" +
            "<tev:TopicNamespaceLocation>http://www.onvif.org/onvif/ver10/topics/topicns.xml</tev:TopicNamespaceLocation>" +
            "<wsnt:FixedTopicSet>true</wsnt:FixedTopicSet>" +
            (if (hears) soundTopicSet else "<wstop:TopicSet/>") +
            "<wsnt:TopicExpressionDialect>$TOPIC_DIALECT</wsnt:TopicExpressionDialect>" +
            "<tev:MessageContentFilterDialect>http://www.onvif.org/ver10/tev/messageContentFilter/ItemFilter</tev:MessageContentFilterDialect>" +
            "<tev:MessageContentSchemaLocation>http://www.onvif.org/onvif/ver10/schema/onvif.xsd</tev:MessageContentSchemaLocation>" +
            "</tev:GetEventPropertiesResponse>"

    private val soundTopicSet =
        "<wstop:TopicSet><tns1:AudioAnalytics><Audio><DetectedSound wstop:topic=\"true\">" +
            "<tt:MessageDescription IsProperty=\"true\">" +
            "<tt:Source><tt:SimpleItemDescription Name=\"$SOUND_SOURCE\" Type=\"tt:ReferenceToken\"/></tt:Source>" +
            "<tt:Data><tt:SimpleItemDescription Name=\"$SOUND_DATA\" Type=\"xs:boolean\"/>" +
            "<tt:SimpleItemDescription Name=\"$SOUND_LOUDNESS\" Type=\"xs:float\"/></tt:Data>" +
            "</tt:MessageDescription></DetectedSound></Audio></tns1:AudioAnalytics></wstop:TopicSet>"

    /** `PT10S`, `PT1M` and the like, as ONVIF writes how long; `null` for anything else. */
    private fun duration(text: String): Duration? {
        val match = DURATION.matchEntire(text.trim()) ?: return null
        val (minutes, seconds) = match.destructured
        if (minutes.isEmpty() && seconds.isEmpty()) return null
        return (minutes.toIntOrNull() ?: 0).minutes + (seconds.toIntOrNull() ?: 0).seconds
    }

    private fun envelope(body: String) =
        """<?xml version="1.0" encoding="UTF-8"?>""" +
            """<s:Envelope xmlns:s="$SOAP" xmlns:tds="$DEVICE_WSDL" xmlns:trt="$MEDIA_WSDL" xmlns:tt="$SCHEMA" """ +
            """xmlns:tev="$EVENTS_WSDL" xmlns:wsnt="$NOTIFICATION" xmlns:wsa5="$ADDRESSING_2005" xmlns:wstop="$TOPICS" """ +
            """xmlns:tns1="$ONVIF_TOPICS" xmlns:xs="http://www.w3.org/2001/XMLSchema">""" +
            "<s:Body>$body</s:Body></s:Envelope>"

    private fun fault(code: String, reason: String, status: Int = 400) = Answer(
        """<?xml version="1.0" encoding="UTF-8"?>""" +
            """<s:Envelope xmlns:s="$SOAP" xmlns:ter="$ERROR">""" +
            "<s:Body><s:Fault><s:Code><s:Value>s:Sender</s:Value>" +
            "<s:Subcode><s:Value>$code</s:Value></s:Subcode></s:Code>" +
            "<s:Reason><s:Text xml:lang=\"en\">${escape(reason)}</s:Text></s:Reason>" +
            "</s:Fault></s:Body></s:Envelope>",
        status,
    )

    /**
     * Whether the request carries a WS-Security UsernameToken this device accepts: the digest is
     * SHA-1 over the nonce, the time the client wrote, and the password.
     */
    private fun signedIn(request: String): Boolean {
        if (tag(request, "Username") != username) return false
        val digest = tag(request, "Password") ?: return false
        // A nonce that isn't base64 is a wrong sign-in, not a reason to stop answering.
        val nonce = tag(request, "Nonce")?.let { text -> runCatching { NONCE.decode(text.filterNot(Char::isWhitespace)) }.getOrNull() } ?: return false
        val created = tag(request, "Created") ?: return false
        return digest == wsSecurityDigest(nonce, created, password)
    }

    private fun deviceService(host: String) = "http://$host:$servicePort$DEVICE_SERVICE_PATH"

    /** Scopes are URIs, listed apart by spaces: a name with one in it is sent percent-encoded, or it'd be cut at the first word. */
    private fun scopes() =
        "onvif://www.onvif.org/type/video_encoder onvif://www.onvif.org/Profile/Streaming onvif://www.onvif.org/Profile/S " +
            "onvif://www.onvif.org/name/${uriPart(name)} onvif://www.onvif.org/hardware/Vigil"

    /** [text] with all but URI's unreserved characters as `%XX` of its UTF-8 bytes, which is markup-safe too. */
    private fun uriPart(text: String): String = buildString {
        for (byte in text.encodeToByteArray()) {
            val c = byte.toInt() and 0xFF
            if (c.toChar().let { it.isLetterOrDigit() && c < 0x80 || it in "-._~" }) append(c.toChar())
            else append('%').append(HEX[c shr 4]).append(HEX[c and 0xF])
        }
    }

    private fun dateAndTime(): String {
        val time = now()
        return "<tds:GetSystemDateAndTimeResponse><tds:SystemDateAndTime>" +
            "<tt:DateTimeType>Manual</tt:DateTimeType><tt:DaylightSavings>false</tt:DaylightSavings>" +
            "<tt:TimeZone><tt:TZ>UTC</tt:TZ></tt:TimeZone>" +
            "<tt:UTCDateTime><tt:Time><tt:Hour>${time.hour}</tt:Hour><tt:Minute>${time.minute}</tt:Minute>" +
            "<tt:Second>${time.second}</tt:Second></tt:Time>" +
            "<tt:Date><tt:Year>${time.year}</tt:Year><tt:Month>${time.month}</tt:Month><tt:Day>${time.day}</tt:Day></tt:Date>" +
            "</tt:UTCDateTime></tds:SystemDateAndTime></tds:GetSystemDateAndTimeResponse>"
    }

    private fun capabilities(host: String) =
        "<tds:GetCapabilitiesResponse><tds:Capabilities>" +
            "<tt:Device><tt:XAddr>${deviceService(host)}</tt:XAddr>" +
            "<tt:System><tt:DiscoveryResolve>false</tt:DiscoveryResolve><tt:DiscoveryBye>true</tt:DiscoveryBye>" +
            "<tt:RemoteDiscovery>false</tt:RemoteDiscovery><tt:SystemBackup>false</tt:SystemBackup>" +
            "<tt:SystemLogging>false</tt:SystemLogging><tt:FirmwareUpgrade>false</tt:FirmwareUpgrade>" +
            "</tt:System></tt:Device>" +
            "<tt:Media><tt:XAddr>http://$host:$servicePort$MEDIA_SERVICE_PATH</tt:XAddr>" +
            "<tt:StreamingCapabilities><tt:RTPMulticast>false</tt:RTPMulticast><tt:RTP_TCP>true</tt:RTP_TCP>" +
            "<tt:RTP_RTSP_TCP>true</tt:RTP_RTSP_TCP></tt:StreamingCapabilities></tt:Media>" +
            "<tt:Imaging><tt:XAddr>http://$host:$servicePort$MEDIA_SERVICE_PATH</tt:XAddr></tt:Imaging>".takeIf { stillUrl != null }.orEmpty() +
            "<tt:Events><tt:XAddr>http://$host:$servicePort$EVENTS_SERVICE_PATH</tt:XAddr>" +
            "<tt:WSSubscriptionPolicySupport>false</tt:WSSubscriptionPolicySupport>" +
            "<tt:WSPullPointSupport>true</tt:WSPullPointSupport>" +
            "<tt:WSPausableSubscriptionManagerInterfaceSupport>false</tt:WSPausableSubscriptionManagerInterfaceSupport></tt:Events>" +
            "</tds:Capabilities></tds:GetCapabilitiesResponse>"

    /** The services there are, and, when the client asks for them, what each can do. */
    private fun services(asked: Asked): String {
        val host = asked.host
        val withCapabilities = tag(asked.request, "IncludeCapability")?.equals("true", ignoreCase = true) == true
        fun service(namespace: String, path: String, capabilities: String) =
            "<tds:Service><tds:Namespace>$namespace</tds:Namespace><tds:XAddr>http://$host:$servicePort$path</tds:XAddr>" +
                (if (withCapabilities) "<tds:Capabilities>$capabilities</tds:Capabilities>" else "") +
                "<tds:Version><tt:Major>2</tt:Major><tt:Minor>5</tt:Minor></tds:Version></tds:Service>"
        return "<tds:GetServicesResponse>" +
            service(DEVICE_WSDL, DEVICE_SERVICE_PATH, deviceServiceCapabilities()) +
            service(MEDIA_WSDL, MEDIA_SERVICE_PATH, mediaServiceCapabilities()) +
            service(EVENTS_WSDL, EVENTS_SERVICE_PATH, eventsServiceCapabilities()) +
            "</tds:GetServicesResponse>"
    }

    /** What one service can do, for the service the client called it at. */
    private fun serviceCapabilities(path: String) = when (path) {
        MEDIA_SERVICE_PATH -> "<trt:GetServiceCapabilitiesResponse>${mediaServiceCapabilities()}</trt:GetServiceCapabilitiesResponse>"
        EVENTS_SERVICE_PATH -> "<tev:GetServiceCapabilitiesResponse>${eventsServiceCapabilities()}</tev:GetServiceCapabilitiesResponse>"
        else -> "<tds:GetServiceCapabilitiesResponse>${deviceServiceCapabilities()}</tds:GetServiceCapabilitiesResponse>"
    }

    private fun deviceServiceCapabilities() =
        "<tds:Capabilities>" +
            """<tds:Network IPFilter="false" ZeroConfiguration="false" IPVersion6="false" DynDNS="false" Dot11Configuration="false" HostnameFromDHCP="false" NTP="0"/>""" +
            """<tds:Security TLS1.0="false" TLS1.1="false" TLS1.2="false" OnboardKeyGeneration="false" AccessPolicyConfig="false" """ +
            """X.509Token="false" SAMLToken="false" KerberosToken="false" UsernameToken="true" HttpDigest="false" RELToken="false"/>""" +
            """<tds:System DiscoveryResolve="false" DiscoveryBye="true" RemoteDiscovery="false" SystemBackup="false" SystemLogging="false" """ +
            """FirmwareUpgrade="false" HttpFirmwareUpgrade="false" HttpSystemBackup="false" HttpSystemLogging="false" HttpSupportInformation="false"/>""" +
            "</tds:Capabilities>"

    private fun mediaServiceCapabilities() =
        """<trt:Capabilities SnapshotUri="${stillUrl != null}" Rotation="false" VideoSourceMode="false" OSD="false">""" +
            """<trt:ProfileCapabilities MaximumNumberOfProfiles="1"/>""" +
            """<trt:StreamingCapabilities RTPMulticast="false" RTP_TCP="true" RTP_RTSP_TCP="true" NonAggregateControl="false" NoRTSPStreaming="false"/>""" +
            "</trt:Capabilities>"

    private fun eventsServiceCapabilities() =
        """<tev:Capabilities WSSubscriptionPolicySupport="false" WSPullPointSupport="true" """ +
            """WSPausableSubscriptionManagerInterfaceSupport="false" MaxNotificationProducers="0" MaxPullPoints="$MAX_SUBSCRIPTIONS"/>"""

    /** The device's name as a host name: letters, digits and hyphens only. */
    private fun hostname() =
        "<tds:GetHostnameResponse><tds:HostnameInformation><tt:FromDHCP>false</tt:FromDHCP>" +
            "<tt:Name>${hostnameOf(name)}</tt:Name></tds:HostnameInformation></tds:GetHostnameResponse>"

    /**
     * The one network the client sees this device on. Android keeps the real hardware address from
     * apps, so the one given is made from this device's identity: stable, and marked as not a
     * manufacturer's, which is what recorders that tell cameras apart by it need.
     */
    private fun networkInterfaces(host: String) =
        """<tds:GetNetworkInterfacesResponse><tds:NetworkInterfaces token="$NETWORK_INTERFACE">""" +
            "<tt:Enabled>true</tt:Enabled><tt:Info><tt:HwAddress>${hardwareAddress()}</tt:HwAddress><tt:MTU>1500</tt:MTU></tt:Info>" +
            "<tt:IPv4><tt:Enabled>true</tt:Enabled><tt:Config>" +
            "<tt:FromDHCP><tt:Address>${escape(host)}</tt:Address><tt:PrefixLength>${prefixLength(host) ?: 24}</tt:PrefixLength></tt:FromDHCP>" +
            "<tt:DHCP>true</tt:DHCP></tt:Config></tt:IPv4>" +
            "</tds:NetworkInterfaces></tds:GetNetworkInterfacesResponse>"

    /** A locally administered MAC address made from [uuid]: `02:` and five bytes of its digest. */
    @OptIn(ExperimentalStdlibApi::class)
    private fun hardwareAddress() =
        (listOf(0x02.toByte()) + Sha1.digest(uuid.encodeToByteArray()).take(5)).joinToString(":") { it.toHexString() }

    private fun deviceInformation() =
        "<tds:GetDeviceInformationResponse>" +
            "<tds:Manufacturer>Vigil</tds:Manufacturer><tds:Model>${escape(name)}</tds:Model>" +
            "<tds:FirmwareVersion>1</tds:FirmwareVersion><tds:SerialNumber>$uuid</tds:SerialNumber>" +
            "<tds:HardwareId>vigil-device-camera</tds:HardwareId>" +
            "</tds:GetDeviceInformationResponse>"

    /** One video source and one profile: a phone has one lens pointed at one thing. */
    private fun videoSources(): String {
        val shown = picture()
        return "<trt:GetVideoSourcesResponse>" +
            """<trt:VideoSources token="$SOURCE"><tt:Framerate>${shown.frameRate}</tt:Framerate>""" +
            "<tt:Resolution><tt:Width>${shown.width}</tt:Width><tt:Height>${shown.height}</tt:Height></tt:Resolution>" +
            "</trt:VideoSources></trt:GetVideoSourcesResponse>"
    }

    private fun profiles() =
        "<trt:GetProfilesResponse>${profile()}</trt:GetProfilesResponse>"

    private fun profile(element: String = "trt:Profiles") =
        """<$element fixed="true" token="$PROFILE"><tt:Name>${escape(name)}</tt:Name>""" +
            videoSourceConfiguration("tt:VideoSourceConfiguration") +
            videoEncoderConfiguration("tt:VideoEncoderConfiguration") +
            "</$element>"

    private fun videoSourceConfiguration(element: String): String {
        val shown = picture()
        return """<$element token="$SOURCE"><tt:Name>$SOURCE</tt:Name>""" +
            "<tt:UseCount>1</tt:UseCount><tt:SourceToken>$SOURCE</tt:SourceToken>" +
            """<tt:Bounds x="0" y="0" width="${shown.width}" height="${shown.height}"/></$element>"""
    }

    /**
     * How the camera encodes, as it really does: the size and rate it's sending, the bit rate it
     * was given, a keyframe every [OnvifPicture.keyframeInterval] pictures, and the H.264 profile
     * the encoder chose. Multicast and SessionTimeout are required by ONVIF's schema, and strict
     * parsers reject a configuration without them; this camera doesn't multicast.
     */
    private fun videoEncoderConfiguration(element: String): String {
        val shown = picture()
        return """<$element token="$ENCODER"><tt:Name>$ENCODER</tt:Name>""" +
            "<tt:UseCount>1</tt:UseCount><tt:Encoding>H264</tt:Encoding>" +
            "<tt:Resolution><tt:Width>${shown.width}</tt:Width><tt:Height>${shown.height}</tt:Height></tt:Resolution>" +
            "<tt:Quality>$QUALITY</tt:Quality>" +
            "<tt:RateControl><tt:FrameRateLimit>${shown.frameRate}</tt:FrameRateLimit><tt:EncodingInterval>1</tt:EncodingInterval>" +
            "<tt:BitrateLimit>${shown.bitRate / 1000}</tt:BitrateLimit></tt:RateControl>" +
            "<tt:H264><tt:GovLength>${shown.keyframeInterval}</tt:GovLength><tt:H264Profile>${shown.h264Profile}</tt:H264Profile></tt:H264>" +
            "<tt:Multicast><tt:Address><tt:Type>IPv4</tt:Type><tt:IPv4Address>0.0.0.0</tt:IPv4Address></tt:Address>" +
            "<tt:Port>0</tt:Port><tt:TTL>1</tt:TTL><tt:AutoStart>false</tt:AutoStart></tt:Multicast>" +
            "<tt:SessionTimeout>PT60S</tt:SessionTimeout></$element>"
    }

    /**
     * What the encoder could be set to. Nothing can be changed over ONVIF — the phone's own
     * settings choose the picture — so every range is the one value it's sending now.
     */
    private fun videoEncoderOptions(): String {
        val shown = picture()
        val h264 = "<tt:ResolutionsAvailable><tt:Width>${shown.width}</tt:Width><tt:Height>${shown.height}</tt:Height></tt:ResolutionsAvailable>" +
            range("GovLengthRange", shown.keyframeInterval) +
            range("FrameRateRange", shown.frameRate) +
            range("EncodingIntervalRange", 1) +
            "<tt:H264ProfilesSupported>${shown.h264Profile}</tt:H264ProfilesSupported>"
        return "<trt:GetVideoEncoderConfigurationOptionsResponse><trt:Options>" +
            range("QualityRange", QUALITY) +
            "<tt:H264>$h264</tt:H264>" +
            "<tt:Extension><tt:H264>$h264${range("BitrateRange", shown.bitRate / 1000)}</tt:H264></tt:Extension>" +
            "</trt:Options></trt:GetVideoEncoderConfigurationOptionsResponse>"
    }

    private fun range(element: String, value: Int) = "<tt:$element><tt:Min>$value</tt:Min><tt:Max>$value</tt:Max></tt:$element>"

    /** No text or pictures drawn over the video, and none can be added. */
    private fun osdOptions() =
        "<trt:GetOSDOptionsResponse><trt:OSDOptions>" +
            """<tt:MaximumNumberOfOSDs Total="0"/><tt:Type>Text</tt:Type><tt:PositionOption>UpperLeft</tt:PositionOption>""" +
            "</trt:OSDOptions></trt:GetOSDOptionsResponse>"

    private fun snapshotUri(host: String): String {
        val url = stillUrl?.invoke(host) ?: return ""
        return "<trt:GetSnapshotUriResponse><trt:MediaUri><tt:Uri>${escape(url)}</tt:Uri>" +
            "<tt:InvalidAfterConnect>false</tt:InvalidAfterConnect>" +
            "<tt:InvalidAfterReboot>false</tt:InvalidAfterReboot><tt:Timeout>PT60S</tt:Timeout>" +
            "</trt:MediaUri></trt:GetSnapshotUriResponse>"
    }

    private fun streamUri(host: String) =
        "<trt:GetStreamUriResponse><trt:MediaUri>" +
            "<tt:Uri>${escape(streamUrl(host))}</tt:Uri>" +
            "<tt:InvalidAfterConnect>false</tt:InvalidAfterConnect>" +
            "<tt:InvalidAfterReboot>false</tt:InvalidAfterReboot><tt:Timeout>PT60S</tt:Timeout>" +
            "</trt:MediaUri></trt:GetStreamUriResponse>"

    /** One call as it arrived: what was sent, the address the client reached us at, and the path. */
    private class Asked(val request: String, val host: String, val path: String)

    private class Action(val name: String, val needsSignIn: Boolean = true, val reply: (Asked) -> String) {
        private val element = calling(name)

        fun isIn(request: String) = element.containsMatchIn(request)
    }

    private val actions = listOf(
        // Unauthenticated on purpose: clients read the clock to build the password digest, and ask
        // what the device is and can do before they sign in, as ONVIF lets them.
        Action("GetSystemDateAndTime", needsSignIn = false) { dateAndTime() },
        Action("GetCapabilities", needsSignIn = false) { capabilities(it.host) },
        Action("GetServices", needsSignIn = false) { services(it) },
        Action("GetServiceCapabilities", needsSignIn = false) { serviceCapabilities(it.path) },
        Action("GetHostname", needsSignIn = false) { hostname() },
        // Recorders set the camera's clock to theirs as they add it (Hikvision's first of all);
        // the phone keeps its own, which the network sets, so the time is taken and let go.
        Action("SetSystemDateAndTime") { "<tds:SetSystemDateAndTimeResponse/>" },
        Action("GetDeviceInformation") { deviceInformation() },
        Action("GetScopes") { "<tds:GetScopesResponse><tds:Scopes><tt:ScopeDef>Fixed</tt:ScopeDef>" +
            "<tt:ScopeItem>${scopes()}</tt:ScopeItem></tds:Scopes></tds:GetScopesResponse>" },
        Action("GetNetworkInterfaces") { networkInterfaces(it.host) },
        Action("GetVideoSources") { videoSources() },
        Action("GetVideoSourceConfigurations") {
            "<trt:GetVideoSourceConfigurationsResponse>${videoSourceConfiguration("trt:Configurations")}</trt:GetVideoSourceConfigurationsResponse>"
        },
        Action("GetVideoSourceConfiguration") {
            "<trt:GetVideoSourceConfigurationResponse>${videoSourceConfiguration("trt:Configuration")}</trt:GetVideoSourceConfigurationResponse>"
        },
        Action("GetVideoEncoderConfigurations") {
            "<trt:GetVideoEncoderConfigurationsResponse>${videoEncoderConfiguration("trt:Configurations")}</trt:GetVideoEncoderConfigurationsResponse>"
        },
        Action("GetVideoEncoderConfiguration") {
            "<trt:GetVideoEncoderConfigurationResponse>${videoEncoderConfiguration("trt:Configuration")}</trt:GetVideoEncoderConfigurationResponse>"
        },
        Action("GetVideoEncoderConfigurationOptions") { videoEncoderOptions() },
        Action("GetOSDs") { "<trt:GetOSDsResponse/>" },
        Action("GetOSDOptions") { osdOptions() },
        Action("GetProfiles") { profiles() },
        Action("GetProfile") { "<trt:GetProfileResponse>${profile("trt:Profile")}</trt:GetProfileResponse>" },
        Action("GetStreamUri") { streamUri(it.host) },
        Action("GetSnapshotUri") { snapshotUri(it.host) },
        Action("GetEventProperties") { eventProperties() },
        Action("CreatePullPointSubscription") { subscribe(it.host) },
    )

    /** A call to one subscription, at its own address. */
    private class SubscriptionAction(val name: String, val reply: suspend (request: String, id: String, subscription: Subscription) -> String) {
        private val element = calling(name)

        fun isIn(request: String) = element.containsMatchIn(request)
    }

    private val subscriptionActions = listOf(
        SubscriptionAction("PullMessages") { request, _, subscription -> pull(request, subscription) },
        SubscriptionAction("Renew") { _, _, subscription ->
            subscription.until = TimeSource.Monotonic.markNow() + LIFETIME
            val now = clock()
            "<wsnt:RenewResponse><wsnt:TerminationTime>${now + LIFETIME}</wsnt:TerminationTime><wsnt:CurrentTime>$now</wsnt:CurrentTime></wsnt:RenewResponse>"
        },
        SubscriptionAction("Unsubscribe") { _, id, _ ->
            subscriptions.update { it - id }
            "<wsnt:UnsubscribeResponse/>"
        },
        SubscriptionAction("SetSynchronizationPoint") { _, _, _ -> "<tev:SetSynchronizationPointResponse/>" },
    )

    private companion object {
        const val SOAP = "http://www.w3.org/2003/05/soap-envelope"
        const val ADDRESSING = "http://schemas.xmlsoap.org/ws/2004/08/addressing"
        const val DISCOVERY = "http://schemas.xmlsoap.org/ws/2005/04/discovery"
        const val ANONYMOUS = "$ADDRESSING/role/anonymous"

        /** Where Hello and Bye are addressed: everyone listening for discovery. */
        const val DISCOVERY_URN = "urn:schemas-xmlsoap-org:ws:2005:04:discovery"
        const val NETWORK_WSDL = "http://www.onvif.org/ver10/network/wsdl"
        const val DEVICE_WSDL = "http://www.onvif.org/ver10/device/wsdl"
        const val MEDIA_WSDL = "http://www.onvif.org/ver10/media/wsdl"
        const val SCHEMA = "http://www.onvif.org/ver10/schema"
        const val ERROR = "http://www.onvif.org/ver10/error"
        const val EVENTS_WSDL = "http://www.onvif.org/ver10/events/wsdl"
        const val NOTIFICATION = "http://docs.oasis-open.org/wsn/b-2"
        const val ADDRESSING_2005 = "http://www.w3.org/2005/08/addressing"
        const val TOPICS = "http://docs.oasis-open.org/wsn/t-1"
        const val ONVIF_TOPICS = "http://www.onvif.org/ver10/topics"
        const val TOPIC_DIALECT = "http://www.onvif.org/ver10/tev/topicExpression/ConcreteSet"
        const val SOUND_TOPIC = "tns1:AudioAnalytics/Audio/DetectedSound"
        const val SOUND_SOURCE = "AudioSourceConfigurationToken"
        const val SOUND_DATA = "IsSoundDetected"

        /** Vigil's own: how many decibels a sound stands above the room. Other viewers ignore it. */
        const val SOUND_LOUDNESS = "Loudness"
        const val AUDIO_SOURCE = "AudioSource"

        /** How long a subscription lasts without a pull or a renewal. */
        val LIFETIME = 10.minutes

        /** The longest a pull is held open, however long it asks for. */
        val MAX_PULL = 20.seconds
        const val PENDING = 32
        const val MAX_SUBSCRIPTIONS = 16
        const val SOURCE = "VideoSource"
        const val ENCODER = "VideoEncoder"
        const val NETWORK_INTERFACE = "eth0"

        /** ONVIF's quality is the camera's own scale; this one has a single setting. */
        const val QUALITY = 5
        /** Viewers keep this token for the camera: `DEVICE_CAMERA_ONVIF_PROFILE` in the domain is the same. */
        const val PROFILE = "Profile_1"

        /**
         * The text of the first [name] element, whatever namespace prefix it carries. Enough for
         * the few values these requests hold, and it needs no XML parser on this side.
         *
         * The handful of names are known, so each pattern is built once rather than per call:
         * signing in alone looks up four of them on every request.
         */
        fun tag(xml: String, name: String): String? =
            LOOKUPS.getValue(name).find(xml)?.groupValues?.get(1)?.trim()

        private val DURATION = Regex("""PT(?:(\d+)M)?(?:(\d+)S)?""")
        private val WHITESPACE = Regex("""\s+""")

        /** Nonces as clients send them: padded or not. */
        private val NONCE = Base64.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)

        /**
         * The element of the call [name], with any prefix, and not one whose name only starts the
         * same: `GetProfile` mustn't answer `GetProfiles`, nor `GetVideoEncoderConfiguration` its options.
         */
        fun calling(name: String) = Regex("""<(?:[A-Za-z0-9_.-]+:)?$name[\s/>]""")

        /** [name] as a host name: lower-case letters, digits and single hyphens, at most 63 of them. */
        fun hostnameOf(name: String): String = name.lowercase()
            .map { if (it in 'a'..'z' || it in '0'..'9') it else '-' }
            .joinToString("")
            .replace(Regex("-+"), "-")
            .trim('-')
            .take(63)
            .trimEnd('-')
            .ifEmpty { "vigil" }

        private val LOOKUPS = listOf("Types", "MessageID", "Username", "Password", "Nonce", "Created", "Timeout", "MessageLimit", "IncludeCapability")
            .associateWith { Regex("""<(?:[A-Za-z0-9_.-]+:)?$it\b[^>]*>([^<]*)<""") }

        fun escape(text: String) = text
            .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    }
}

/**
 * An ONVIF identity for a device, built from something about it that doesn't change — its name,
 * say. The same text always gives the same identity, so a recorder that added the camera still
 * recognises it after a restart, and two devices with different names never collide.
 */
@OptIn(ExperimentalStdlibApi::class)
fun onvifUuid(identity: String): String = Sha1.digest(identity.encodeToByteArray()).toHexString().let { hex ->
    listOf(0 to 8, 8 to 12, 12 to 16, 16 to 20, 20 to 32).joinToString("-") { (from, to) -> hex.substring(from, to) }
}

/** Where [OnvifResponder.answer] is reached; a probe's reply sends clients to the first. */
const val DEVICE_SERVICE_PATH = "/onvif/device_service"
const val MEDIA_SERVICE_PATH = "/onvif/media_service"
const val EVENTS_SERVICE_PATH = "/onvif/event_service"

/** Where each event subscription is reached, followed by its own name. */
const val SUBSCRIPTION_PATH = "/onvif/subscription/"

/** The address WS-Discovery probes arrive on. */
const val DISCOVERY_GROUP = "239.255.255.250"
const val DISCOVERY_PORT = 3702

/**
 * The size and rate the camera is sending, which ONVIF clients read before they open the stream.
 *
 * @param bitRate bits a second the encoder was given.
 * @param keyframeInterval pictures from one keyframe to the next.
 * @param h264Profile the H.264 profile the encoder is using, as ONVIF names it.
 */
class OnvifPicture(
    val width: Int,
    val height: Int,
    val frameRate: Int,
    val bitRate: Int = 4_096_000,
    val keyframeInterval: Int = frameRate,
    val h264Profile: String = "Baseline",
)

/** A moment in UTC, as ONVIF's `SystemDateAndTime` spells one out. */
class OnvifTime(
    val year: Int,
    val month: Int,
    val day: Int,
    val hour: Int,
    val minute: Int,
    val second: Int,
)

private const val HEX = "0123456789ABCDEF"
