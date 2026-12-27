package io.github.tiper.vigil.data.onvif

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.data.local.splitCredentials
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.CameraInfo
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.OnvifDevice
import io.github.tiper.vigil.domain.model.OnvifProfile
import io.github.tiper.vigil.domain.model.OnvifUnauthorizedException
import io.github.tiper.vigil.domain.model.OnvifUnsupportedException
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.Url
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import kotlinx.datetime.toInstant

/** ONVIF Device, Media (ver10, or ver20 on cameras with only that), PTZ (ver20) and Events (ver10) operations. */
@Inject
@SingleIn(AppScope::class)
internal class OnvifClient(private val soap: OnvifSoapClient) {

    private data class Endpoints(val media: String, val mediaVer20: Boolean, val ptz: String?, val events: String?, val clockOffsetSeconds: Long)

    private val mutex = Mutex()
    private val endpoints = mutableMapOf<String, Endpoints>()

    /** Snapshot URIs by device and profile, asked once and dropped with the device's [endpoints]. */
    private val snapshotUris = mutableMapOf<Pair<String, String>, String>()

    /** Whether a device's profile zooms, asked once and dropped with the device's [endpoints]: another camera may have its address. */
    private val zooms = mutableMapOf<Pair<String, String>, Boolean>()

    suspend fun inspect(deviceUrl: String, credentials: Credentials?): OnvifDevice = coroutineScope {
        val services = endpoints(deviceUrl, credentials, refresh = true)
        val info = async { catching { call(deviceUrl, GET_DEVICE_INFORMATION, credentials, services.clockOffsetSeconds) }.getOrNull() }
        val profiles = profiles(services, credentials)
        // Some servers (Dafang Hacks') link no profile to their PTZ configuration but turn the
        // camera whichever profile a move names: one that has a configuration at all turns.
        val ptzUnlinked = services.ptz != null && profiles.none { it.ptzConfiguration != null } &&
            catching { call(services.ptz, GET_PTZ_CONFIGURATIONS, credentials, services.clockOffsetSeconds) }
                .getOrNull()?.children("PTZConfiguration")?.isNotEmpty() == true
        // A recorder has a profile per channel, too many to ask about in turn.
        val found = profiles.map { async { profile(it, services, deviceUrl, credentials, ptzUnlinked) } }.awaitAll().filterNotNull()
        OnvifDevice(
            deviceServiceUrl = deviceUrl,
            manufacturer = info.await()?.child("Manufacturer")?.text?.ifEmpty { null },
            model = info.await()?.child("Model")?.text?.ifEmpty { null },
            profiles = found,
            firmware = info.await()?.child("FirmwareVersion")?.text?.trim()?.ifEmpty { null },
        )
    }

    private suspend fun profiles(services: Endpoints, credentials: Credentials?): List<XmlElement> =
        call(services.media, if (services.mediaVer20) GET_PROFILES_VER20 else GET_PROFILES, credentials, services.clockOffsetSeconds).children("Profiles")

    private suspend fun profile(profile: XmlElement, services: Endpoints, deviceUrl: String, credentials: Credentials?, ptzUnlinked: Boolean): OnvifProfile? = coroutineScope {
        val token = profile.attributes["token"] ?: return@coroutineScope null
        val encoder = profile.child("VideoEncoderConfiguration") ?: profile.path("Configurations", "VideoEncoder")
        val resolution = encoder?.child("Resolution")
        val stream = async { mediaUri(services, UriKind.STREAM, token, credentials) }
        val snapshot = async { mediaUri(services, UriKind.SNAPSHOT, token, credentials) }
        val rtsp = stream.await()?.let(::splitCredentials)
        val still = snapshot.await()?.let(::splitCredentials)
        OnvifProfile(
            token = token,
            name = profile.child("Name")?.text?.ifEmpty { null } ?: token,
            // Some servers (Dafang Hacks') say 0 × 0 for a size they don't know.
            width = resolution?.child("Width")?.text?.toIntOrNull()?.takeIf { it > 0 },
            height = resolution?.child("Height")?.text?.toIntOrNull()?.takeIf { it > 0 },
            rtspUrl = rtsp?.let { withHostOf(it.first, deviceUrl, keepPort = true) },
            snapshotUrl = still?.let { withHostOf(it.first, deviceUrl, keepPort = true) },
            supportsPtz = services.ptz != null && (ptzUnlinked || profile.ptzConfiguration != null),
            videoSource = (profile.child("VideoSourceConfiguration") ?: profile.path("Configurations", "VideoSource"))
                ?.child("SourceToken")?.text?.ifEmpty { null },
            encoding = encoder?.child("Encoding")?.text?.ifEmpty { null },
            credentials = rtsp?.second ?: still?.second,
        )
    }

    /** Asks the camera to restart. Cameras answer before they go, and some answer without going. */
    suspend fun reboot(deviceUrl: String, credentials: Credentials?) {
        call(deviceUrl, SYSTEM_REBOOT, credentials, endpoints(deviceUrl, credentials).clockOffsetSeconds)
    }

    /** What the camera says it is, with its clock read afresh rather than from when it was first reached. */
    suspend fun information(deviceUrl: String, credentials: Credentials?): CameraInfo {
        val offset = catching { readClockOffset(deviceUrl) }.getOrNull()
        val info = call(deviceUrl, GET_DEVICE_INFORMATION, credentials, offset ?: 0)
        fun field(name: String) = info.child(name)?.text?.trim()?.ifEmpty { null }
        return CameraInfo(
            manufacturer = field("Manufacturer"),
            model = field("Model"),
            firmware = field("FirmwareVersion"),
            serialNumber = field("SerialNumber"),
            hardwareId = field("HardwareId"),
            address = Url(deviceUrl).host,
            clockOffset = offset?.seconds,
        )
    }

    /** Sets the camera's clock to ours in UTC, leaving its time zone as it is. */
    suspend fun setClock(deviceUrl: String, credentials: Credentials?) {
        val now = Clock.System.now().toLocalDateTime(TimeZone.UTC)
        val body = """<SetSystemDateAndTime xmlns="$DEVICE_NAMESPACE"><DateTimeType>Manual</DateTimeType>""" +
            "<DaylightSavings>false</DaylightSavings><UTCDateTime>" +
            """<Date xmlns="$SCHEMA"><Year>${now.year}</Year><Month>${now.month.number}</Month><Day>${now.day}</Day></Date>""" +
            """<Time xmlns="$SCHEMA"><Hour>${now.hour}</Hour><Minute>${now.minute}</Minute><Second>${now.second}</Second></Time>""" +
            "</UTCDateTime></SetSystemDateAndTime>"
        call(deviceUrl, body, credentials, clockOffset(deviceUrl))
        // Requests are signed with the time on the camera's clock, which has just moved.
        forget(deviceUrl)
    }

    suspend fun goHome(deviceUrl: String, profileToken: String, credentials: Credentials?) {
        ptz(deviceUrl, credentials, "GotoHomePosition", profileToken) ?: throw noPtz()
    }

    /** Keeps where the camera is pointing as its home position. */
    suspend fun setHome(deviceUrl: String, profileToken: String, credentials: Credentials?) {
        ptz(deviceUrl, credentials, "SetHomePosition", profileToken) ?: throw noPtz()
    }

    suspend fun move(deviceUrl: String, profileToken: String, credentials: Credentials?, velocity: PtzVelocity) {
        val arguments = """<Velocity><PanTilt x="${velocity.pan.velocity()}" y="${velocity.tilt.velocity()}" xmlns="$SCHEMA"/>""" +
            """<Zoom x="${velocity.zoom.velocity()}" xmlns="$SCHEMA"/></Velocity>"""
        ptz(deviceUrl, credentials, "ContinuousMove", profileToken, arguments) ?: throw noPtz()
    }

    /**
     * Some servers (Dafang Hacks') answer a relative move without moving, and always turn at full
     * speed, but give and take the position in motor steps rather than ONVIF's -1 to 1. On those,
     * goes [amount] from where the camera is; throws [OnvifUnsupportedException] on any other.
     */
    suspend fun step(deviceUrl: String, profileToken: String, credentials: Credentials?, amount: PtzVelocity) {
        val status = try {
            ptz(deviceUrl, credentials, "GetStatus", profileToken)
        } catch (e: OnvifException) {
            throw OnvifUnsupportedException(e.message)
        } ?: throw noPtz()
        val (x, y) = motorSteps(status.position) ?: throw OnvifUnsupportedException("Device has no position in steps")
        val toX = (x + (amount.pan * STEPS_PER_UNIT).roundToInt()).coerceAtLeast(0)
        val toY = (y + (amount.tilt * STEPS_PER_UNIT).roundToInt()).coerceAtLeast(0)
        ptz(deviceUrl, credentials, "AbsoluteMove", profileToken, """<Position><PanTilt x="$toX" y="$toY" xmlns="$SCHEMA"/></Position>""")
    }

    /** Whether the camera's lens zooms, and not only its mount turns. */
    suspend fun canZoom(deviceUrl: String, profileToken: String, credentials: Credentials?): Boolean {
        val key = deviceUrl to profileToken
        mutex.withLock { zooms[key] }?.let { return it }
        val services = endpoints(deviceUrl, credentials)
        val ptz = services.ptz ?: return false
        val nodes = forgettingOnFailure(deviceUrl) { call(ptz, GET_NODES, credentials, services.clockOffsetSeconds) }.children("PTZNode")
        val zooming = nodes.filter { it.path("SupportedPTZSpaces", "ContinuousZoomVelocitySpace") != null }
        val answer = when (zooming.size) {
            0 -> false
            // A server that gives its position in motor steps (Dafang Hacks') claims a zoom for any camera.
            nodes.size -> {
                val status = try {
                    ptz(deviceUrl, credentials, "GetStatus", profileToken)
                } catch (_: OnvifException) {
                    // One that can't say is believed. One that didn't answer hasn't said, and can be asked again.
                    null
                }
                motorSteps(status?.position.orEmpty()) == null
            }
            // A recorder has a node per channel, and some of them zoom.
            else -> forgettingOnFailure(deviceUrl) { node(services, profileToken, credentials) }.let { node -> node == null || zooming.any { it.attributes["token"] == node } }
        }
        mutex.withLock { zooms[key] = answer }
        return answer
    }

    /** The PTZ node that turns what [profileToken] shows, if the device says. */
    private suspend fun node(services: Endpoints, profileToken: String, credentials: Credentials?): String? =
        profiles(services, credentials).firstOrNull { it.attributes["token"] == profileToken }?.ptzConfiguration?.child("NodeToken")?.text

    /** Where the camera says it's pointing, as it words it, in what it answers to GetStatus. */
    private val XmlElement.position: Map<String, String> get() = path("PTZStatus", "Position", "PanTilt")?.attributes.orEmpty()

    suspend fun stop(deviceUrl: String, profileToken: String, credentials: Credentials?) {
        ptz(deviceUrl, credentials, "Stop", profileToken, "<PanTilt>true</PanTilt><Zoom>true</Zoom>")
    }

    suspend fun presets(deviceUrl: String, profileToken: String, credentials: Credentials?): List<PtzPreset> =
        ptz(deviceUrl, credentials, "GetPresets", profileToken)?.let(::parsePresets).orEmpty()

    suspend fun goToPreset(deviceUrl: String, profileToken: String, credentials: Credentials?, presetToken: String) =
        presetCommand(deviceUrl, profileToken, credentials, "GotoPreset", "PresetToken", presetToken)

    /** Saves where the camera is pointing as a new position called [name]. */
    suspend fun savePreset(deviceUrl: String, profileToken: String, credentials: Credentials?, name: String) =
        presetCommand(deviceUrl, profileToken, credentials, "SetPreset", "PresetName", name)

    suspend fun deletePreset(deviceUrl: String, profileToken: String, credentials: Credentials?, presetToken: String) =
        presetCommand(deviceUrl, profileToken, credentials, "RemovePreset", "PresetToken", presetToken)

    private suspend fun presetCommand(deviceUrl: String, profileToken: String, credentials: Credentials?, command: String, field: String, value: String) {
        ptz(deviceUrl, credentials, command, profileToken, "<$field>${value.xmlEscaped()}</$field>") ?: throw noPtz()
    }

    /** Sends [operation] on [profileToken] to the PTZ service; `null` if the device has none. */
    private suspend fun ptz(deviceUrl: String, credentials: Credentials?, operation: String, profileToken: String, arguments: String = ""): XmlElement? {
        val services = endpoints(deviceUrl, credentials)
        val ptz = services.ptz ?: return null
        val body = """<$operation xmlns="$PTZ_NAMESPACE"><ProfileToken>${profileToken.xmlEscaped()}</ProfileToken>$arguments</$operation>"""
        return forgettingOnFailure(deviceUrl) { call(ptz, body, credentials, services.clockOffsetSeconds) }
    }

    private fun noPtz() = OnvifException("Device has no PTZ service")

    /** Where the camera serves a still picture of [profileToken], if it does. */
    suspend fun snapshotUri(deviceUrl: String, profileToken: String, credentials: Credentials?): String? {
        val key = deviceUrl to profileToken
        mutex.withLock { snapshotUris[key] }?.let { return it }
        val services = endpoints(deviceUrl, credentials)
        val uri = mediaUri(services, UriKind.SNAPSHOT, profileToken, credentials)?.let { withHostOf(it, deviceUrl, keepPort = true) }
        // Only kept while the endpoints it was asked of are, so dropping those drops it too.
        if (uri != null) mutex.withLock { if (endpoints[deviceUrl] == services) snapshotUris[key] = uri }
        return uri
    }

    /** Has [snapshotUri] ask the camera again: it no longer serves the picture where it said. */
    suspend fun forgetSnapshotUri(deviceUrl: String, profileToken: String) {
        mutex.withLock { snapshotUris.remove(deviceUrl to profileToken) }
    }

    /**
     * What the camera detects (motion, people, vehicles, line crossings), the likeliest to matter of each answer,
     * through a PullPoint subscription that lasts as long as the flow is collected. Throws
     * [OnvifUnsupportedException] if the device has no events service. A sound the camera says stood
     * fewer than [quietestSound] decibels above the room isn't one; one it doesn't measure always is.
     */
    fun detections(deviceUrl: String, credentials: Credentials?, quietestSound: Float? = null): Flow<Detection> = flow {
        val services = endpoints(deviceUrl, credentials)
        val events = services.events ?: throw OnvifUnsupportedException("Device has no events service")
        val offset = services.clockOffsetSeconds
        suspend fun <T> asking(block: suspend () -> T) = forgettingOnFailure(deviceUrl) { block() }
        val reference = asking { call(events, CREATE_PULL_POINT_SUBSCRIPTION, credentials, offset, CREATE_PULL_POINT_SUBSCRIPTION_ACTION) }.child("SubscriptionReference")
        val subscription = reference?.child("Address")?.text?.ifEmpty { null }
            ?.let { withHostOf(it, deviceUrl, keepPort = false) }
            ?: throw OnvifException("No subscription address")
        val parameters = OnvifSoapClient.referenceParameters(reference)
        suspend fun ask(body: String, action: String) = soap.call(subscription, body, credentials, offset, action, parameters)
        try {
            var renewed = TimeSource.Monotonic.markNow()
            while (true) {
                if (renewed.elapsedNow() > RENEW_EVERY) {
                    // Some cameras extend the subscription on every pull instead, and refuse this.
                    catching { ask(RENEW, RENEW_ACTION) }
                    renewed = TimeSource.Monotonic.markNow()
                }
                val asked = TimeSource.Monotonic.markNow()
                val messages = asking { ask(PULL_MESSAGES, PULL_MESSAGES_ACTION) }.children("NotificationMessage")
                // Cameras often say "motion" and "person" about the same thing at once.
                messages.mapNotNull { detection(it, quietestSound) }.minOrNull()?.let { emit(it) }
                // Long polling: a camera that answers at once instead of waiting mustn't be asked in a tight loop.
                if (messages.isEmpty() && asked.elapsedNow() < MIN_PULL) delay(MIN_PULL)
            }
        } finally {
            withContext(NonCancellable) {
                withTimeoutOrNull(UNSUBSCRIBE_TIMEOUT) { catching { ask(UNSUBSCRIBE, UNSUBSCRIBE_ACTION) } }
            }
        }
    }

    /** The kinds of detection the camera says it reports. Throws [OnvifUnsupportedException] if the device has no events service. */
    suspend fun detectionKinds(deviceUrl: String, credentials: Credentials?): Set<Detection> {
        val services = endpoints(deviceUrl, credentials)
        val events = services.events ?: throw OnvifUnsupportedException("Device has no events service")
        return detectionKinds(forgettingOnFailure(deviceUrl) { call(events, GET_EVENT_PROPERTIES, credentials, services.clockOffsetSeconds, GET_EVENT_PROPERTIES_ACTION) })
    }

    /**
     * Runs [block], and when the camera refuses it drops what was learnt about [deviceUrl]: a camera
     * whose clock moved (an NTP sync after a power cut) refuses requests signed with the old offset,
     * so the next attempt reads its clock and services again. One that didn't answer keeps what was
     * learnt: asking it all again would only wait for it three times over.
     */
    private suspend fun <T> forgettingOnFailure(deviceUrl: String, block: suspend () -> T): T = try {
        block()
    } catch (e: OnvifUnauthorizedException) {
        forget(deviceUrl)
        throw e
    } catch (e: OnvifException) {
        forget(deviceUrl)
        throw e
    }

    private suspend fun forget(deviceUrl: String) = mutex.withLock {
        endpoints.remove(deviceUrl)
        snapshotUris.keys.removeAll { it.first == deviceUrl }
        zooms.keys.removeAll { it.first == deviceUrl }
    }

    private val XmlElement.ptzConfiguration: XmlElement? get() = child("PTZConfiguration") ?: path("Configurations", "PTZ")

    private enum class UriKind(val ver10: String, val ver20: String) {
        STREAM(GET_STREAM_URI, GET_STREAM_URI_VER20),
        SNAPSHOT(GET_SNAPSHOT_URI, GET_SNAPSHOT_URI_VER20),
    }

    private suspend fun mediaUri(services: Endpoints, kind: UriKind, token: String, credentials: Credentials?): String? =
        catching {
            val request = if (services.mediaVer20) kind.ver20 else kind.ver10
            val answer = call(services.media, request.replace(TOKEN, token.xmlEscaped()), credentials, services.clockOffsetSeconds)
            (answer.child("Uri") ?: answer.path("MediaUri", "Uri"))?.text?.ifEmpty { null }
        }.getOrNull()

    /** Not under [mutex] while it's asking: a camera that's away must only hold up itself. */
    private suspend fun endpoints(deviceUrl: String, credentials: Credentials?, refresh: Boolean = false): Endpoints {
        if (!refresh) mutex.withLock { endpoints[deviceUrl] }?.let { return it }
        val offset = clockOffset(deviceUrl)
        val services = catching { fromCapabilities(deviceUrl, credentials, offset) }.getOrElse { error ->
            if (error is OnvifUnauthorizedException) throw error
            fromServices(deviceUrl, credentials, offset)
        }
        val found = services.copy(
            media = withHostOf(services.media, deviceUrl, keepPort = false),
            ptz = services.ptz?.let { withHostOf(it, deviceUrl, keepPort = false) },
            events = services.events?.let { withHostOf(it, deviceUrl, keepPort = false) },
        )
        mutex.withLock {
            // Fresh services may have moved, so the URIs asked of the old ones go.
            if (endpoints.put(deviceUrl, found) != found) snapshotUris.keys.removeAll { it.first == deviceUrl }
            // A camera of the same make has the same services, and not always the same lens.
            zooms.keys.removeAll { it.first == deviceUrl }
        }
        return found
    }

    private suspend fun fromCapabilities(deviceUrl: String, credentials: Credentials?, offset: Long): Endpoints {
        val capabilities = call(deviceUrl, GET_CAPABILITIES, credentials, offset).child("Capabilities")
        fun address(service: String) = capabilities?.path(service, "XAddr")?.text?.ifEmpty { null }
        return Endpoints(address("Media") ?: throw OnvifException("No media service"), mediaVer20 = false, address("PTZ"), address("Events"), offset)
    }

    private suspend fun fromServices(deviceUrl: String, credentials: Credentials?, offset: Long): Endpoints {
        val services = call(deviceUrl, GET_SERVICES, credentials, offset).children("Service")
            .associate { it.child("Namespace")?.text to it.child("XAddr")?.text }
        val media = services[MEDIA_NAMESPACE] ?: services[MEDIA_VER20_NAMESPACE] ?: throw OnvifException("No media service")
        return Endpoints(media, MEDIA_NAMESPACE !in services, services[PTZ_NAMESPACE], services[EVENTS_NAMESPACE], offset)
    }

    /** Device clock minus ours, in seconds; 0 when the device won't say. */
    private suspend fun clockOffset(deviceUrl: String): Long = catching { readClockOffset(deviceUrl) }.getOrDefault(0)

    private suspend fun readClockOffset(deviceUrl: String): Long {
        val utc = call(deviceUrl, GET_SYSTEM_DATE_AND_TIME, credentials = null, clockOffsetSeconds = 0)
            .path("SystemDateAndTime", "UTCDateTime")!!
        fun part(vararg path: String) = utc.path(*path)!!.text.toInt()
        // Some servers (Dafang Hacks') give the year since 1900, as C keeps it: 126 for 2026.
        val year = part("Date", "Year").let { if (it < 1900) it + 1900 else it }
        val device = LocalDateTime(
            year, part("Date", "Month"), part("Date", "Day"),
            part("Time", "Hour"), part("Time", "Minute"), part("Time", "Second"),
        )
        return device.toInstant(TimeZone.UTC).epochSeconds - Clock.System.now().epochSeconds
    }

    private suspend fun call(url: String, body: String, credentials: Credentials?, clockOffsetSeconds: Long, action: String? = null) =
        soap.call(url, body, credentials, clockOffsetSeconds, action)

    private fun Float.velocity(): String = coerceIn(-1f, 1f).toString()

    companion object {
        /**
         * The motor steps a PanTilt position's attributes give, or null if it isn't in steps. They're
         * written as whole numbers, unlike ONVIF's -1 to 1 and the degrees yi-hack's server gives.
         */
        internal fun motorSteps(position: Map<String, String>): Pair<Int, Int>? {
            val x = position["x"]?.toIntOrNull() ?: return null
            val y = position["y"]?.toIntOrNull() ?: return null
            return (x to y).takeUnless { abs(x) <= 1 && abs(y) <= 1 }
        }

        private const val SCHEMA = "http://www.onvif.org/ver10/schema"
        private const val DEVICE_NAMESPACE = "http://www.onvif.org/ver10/device/wsdl"
        private const val MEDIA_NAMESPACE = "http://www.onvif.org/ver10/media/wsdl"
        private const val MEDIA_VER20_NAMESPACE = "http://www.onvif.org/ver20/media/wsdl"
        private const val PTZ_NAMESPACE = "http://www.onvif.org/ver20/ptz/wsdl"

        /** Motor steps to a [PtzVelocity] of 1 for [step]: about 2600 turn a Dafang all the way round. */
        private const val STEPS_PER_UNIT = 2000
        private const val EVENTS_NAMESPACE = "http://www.onvif.org/ver10/events/wsdl"
        private const val NOTIFICATION_NAMESPACE = "http://docs.oasis-open.org/wsn/b-2"
        private const val TOKEN = "{token}"

        private const val GET_SYSTEM_DATE_AND_TIME = """<GetSystemDateAndTime xmlns="http://www.onvif.org/ver10/device/wsdl"/>"""
        private const val GET_CAPABILITIES =
            """<GetCapabilities xmlns="http://www.onvif.org/ver10/device/wsdl"><Category>All</Category></GetCapabilities>"""
        private const val GET_SERVICES =
            """<GetServices xmlns="http://www.onvif.org/ver10/device/wsdl"><IncludeCapability>false</IncludeCapability></GetServices>"""
        private const val SYSTEM_REBOOT = """<SystemReboot xmlns="http://www.onvif.org/ver10/device/wsdl"/>"""
        private const val GET_DEVICE_INFORMATION = """<GetDeviceInformation xmlns="http://www.onvif.org/ver10/device/wsdl"/>"""
        private const val GET_PROFILES = """<GetProfiles xmlns="$MEDIA_NAMESPACE"/>"""
        private const val GET_PROFILES_VER20 = """<GetProfiles xmlns="$MEDIA_VER20_NAMESPACE"><Type>All</Type></GetProfiles>"""
        private const val GET_PTZ_CONFIGURATIONS = """<GetConfigurations xmlns="$PTZ_NAMESPACE"/>"""
        private const val GET_NODES = """<GetNodes xmlns="$PTZ_NAMESPACE"/>"""
        private const val GET_STREAM_URI = """<GetStreamUri xmlns="$MEDIA_NAMESPACE"><StreamSetup>""" +
            """<Stream xmlns="$SCHEMA">RTP-Unicast</Stream><Transport xmlns="$SCHEMA"><Protocol>RTSP</Protocol></Transport>""" +
            "</StreamSetup><ProfileToken>$TOKEN</ProfileToken></GetStreamUri>"
        private const val GET_STREAM_URI_VER20 =
            """<GetStreamUri xmlns="$MEDIA_VER20_NAMESPACE"><Protocol>RTSP</Protocol><ProfileToken>$TOKEN</ProfileToken></GetStreamUri>"""
        private const val GET_SNAPSHOT_URI_VER20 = """<GetSnapshotUri xmlns="$MEDIA_VER20_NAMESPACE"><ProfileToken>$TOKEN</ProfileToken></GetSnapshotUri>"""

        /** Asked for this long, and renewed halfway through. */
        private val SUBSCRIPTION = 10.minutes
        private val RENEW_EVERY = SUBSCRIPTION / 2
        /** Under the HTTP client's 15 s socket timeout, so a quiet camera isn't taken for a dead one. */
        private val PULL_TIMEOUT = 10.seconds
        private val MIN_PULL = 1.seconds
        private val UNSUBSCRIBE_TIMEOUT = 3.seconds

        private const val GET_EVENT_PROPERTIES_ACTION = "$EVENTS_NAMESPACE/EventPortType/GetEventPropertiesRequest"
        private const val GET_EVENT_PROPERTIES = """<GetEventProperties xmlns="$EVENTS_NAMESPACE"/>"""
        private const val CREATE_PULL_POINT_SUBSCRIPTION_ACTION = "$EVENTS_NAMESPACE/EventPortType/CreatePullPointSubscriptionRequest"
        private const val PULL_MESSAGES_ACTION = "$EVENTS_NAMESPACE/PullPointSubscription/PullMessagesRequest"
        private const val RENEW_ACTION = "http://docs.oasis-open.org/wsn/bw-2/SubscriptionManager/RenewRequest"
        private const val UNSUBSCRIBE_ACTION = "http://docs.oasis-open.org/wsn/bw-2/SubscriptionManager/UnsubscribeRequest"
        private val CREATE_PULL_POINT_SUBSCRIPTION = """<CreatePullPointSubscription xmlns="$EVENTS_NAMESPACE">""" +
            "<InitialTerminationTime>PT${SUBSCRIPTION.inWholeSeconds}S</InitialTerminationTime></CreatePullPointSubscription>"
        private val PULL_MESSAGES = """<PullMessages xmlns="$EVENTS_NAMESPACE">""" +
            "<Timeout>PT${PULL_TIMEOUT.inWholeSeconds}S</Timeout><MessageLimit>32</MessageLimit></PullMessages>"
        private val RENEW = """<Renew xmlns="$NOTIFICATION_NAMESPACE"><TerminationTime>PT${SUBSCRIPTION.inWholeSeconds}S</TerminationTime></Renew>"""
        private const val UNSUBSCRIBE = """<Unsubscribe xmlns="$NOTIFICATION_NAMESPACE"/>"""

        /** What cameras call hearing something: ONVIF's DetectedSound, Dahua's AudioMutation, a baby's cry. */
        private val SOUND_WORDS = listOf("DetectedSound", "SoundDetect", "AudioDetect", "AudioMutation", "Cry")

        /** Topics of the detections worth an alert, matched anywhere in the topic, ignoring case. */
        private val DETECTION_TOPICS = listOf(
            "Motion", "ObjectsInside", "FieldDetector", "Intrusion", "LineDetector", "LineCrossing",
            "People", "Person", "Human", "Vehicle", "Face", "DogCat", "Animal", "SmartEvent",
            *SOUND_WORDS.toTypedArray(),
        )

        /** Words in a topic or its data that say what was seen, as cameras put it. */
        private val DETECTIONS = listOf(
            Detection.Person to listOf("People", "Person", "Human", "Face"),
            Detection.Vehicle to listOf("Vehicle"),
            Detection.Animal to listOf("DogCat", "Animal", "IsPet"),
            Detection.Line to listOf("LineDetector", "LineCrossing", "Crossed"),
            Detection.Sound to SOUND_WORDS,
        )
        private val ON = setOf("true", "1")

        /** How many decibels a sound stood above the room, as a Vigil phone camera tells it. */
        private const val LOUDNESS = "Loudness"

        private fun isDetection(topic: String) = DETECTION_TOPICS.any { topic.contains(it, ignoreCase = true) }

        /** Every kind [words] name, the likeliest to matter first. */
        private fun named(words: String) = DETECTIONS.filter { (_, names) -> names.any { words.contains(it, ignoreCase = true) } }.map { it.first }

        /**
         * What a notification says was just detected, if anything: a detection topic whose data turned
         * on (`IsMotion`, `State`, `IsInside`…), or a line crossing, which carries no on/off state. The
         * state reported when a subscription starts ("Initialized") isn't news.
         */
        internal fun detection(notification: XmlElement, quietestSound: Float? = null): Detection? {
            val topic = notification.child("Topic")?.text ?: return null
            if (!isDetection(topic)) return null
            val message = notification.path("Message", "Message") ?: return null
            if (message.attributes["PropertyOperation"] == "Initialized") return null
            val data = message.child("Data")?.children("SimpleItem").orEmpty()
            val on = data.filter { it.attributes["Value"]?.lowercase() in ON }
            if (on.isEmpty() && !topic.contains("Crossed", ignoreCase = true)) return null
            // Some cameras keep what they saw in the data: ClassTypes="Human", or IsVehicle="true".
            val words = topic + data.joinToString("") { it.attributes["Value"].orEmpty() } + on.joinToString("") { it.attributes["Name"].orEmpty() }
            val detection = named(words).firstOrNull() ?: Detection.Motion
            if (detection == Detection.Sound && quietestSound != null) {
                val loudness = data.firstOrNull { it.attributes["Name"] == LOUDNESS }?.attributes?.get("Value")?.toFloatOrNull()
                if (loudness != null && loudness < quietestSound) return null
            }
            return detection
        }

        /**
         * The kinds of detection in the topics a camera lists as answer to GetEventProperties: for each
         * detection topic, what its name or the names of its data say it sees, or else plain motion.
         */
        internal fun detectionKinds(properties: XmlElement): Set<Detection> {
            val kinds = mutableSetOf<Detection>()
            fun read(element: XmlElement, topic: String) {
                val description = element.child("MessageDescription")
                if (description != null && isDetection(topic)) {
                    val data = description.child("Data")?.children("SimpleItemDescription").orEmpty()
                    kinds += named(topic + data.joinToString("") { it.attributes["Name"].orEmpty() }).ifEmpty { listOf(Detection.Motion) }
                }
                element.children.forEach { if (it !== description) read(it, "$topic/${it.name}") }
            }
            properties.child("TopicSet")?.let { read(it, "") }
            return kinds
        }

        private const val GET_SNAPSHOT_URI = """<GetSnapshotUri xmlns="$MEDIA_NAMESPACE"><ProfileToken>$TOKEN</ProfileToken></GetSnapshotUri>"""

        /** Presets with a token; one without a name goes by its token, as cameras show it. */
        internal fun parsePresets(response: XmlElement): List<PtzPreset> = response.children("Preset").mapNotNull { preset ->
            val token = preset.attributes["token"]?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            PtzPreset(token, preset.child("Name")?.text?.trim()?.ifEmpty { null } ?: token)
        }

        /**
         * Devices often advertise their LAN address even when reached through another (port
         * forwarding, VPN, a hostname). Point [url] at the host the user actually connected to.
         * A service moved to the device's port goes over its scheme too: on a device reached over
         * HTTPS, one advertised as plain HTTP would otherwise send the password in the clear.
         * Anything else such a device names on plain HTTP, such as its still picture, moves to the
         * device's scheme and port too, whatever [keepPort] says.
         */
        fun withHostOf(url: String, deviceUrl: String, keepPort: Boolean): String {
            val device = Url(deviceUrl)
            val target = runCatching { Url(url) }.getOrNull() ?: return url
            return URLBuilder(target).apply {
                host = device.host
                val clearOnSecure = device.protocol == URLProtocol.HTTPS && target.protocol == URLProtocol.HTTP
                if (!keepPort || clearOnSecure) {
                    protocol = device.protocol
                    port = device.port
                }
            }.buildString()
        }
    }
}
