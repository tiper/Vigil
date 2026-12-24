package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.remote.AuthenticatedHttpClients
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.CameraSpeaker
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.StreamSource
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.ByteArrayContent
import io.ktor.http.isSuccess
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class CameraSpeakerTest {
    private val camera = Camera(CameraId("1"), "Dome", StreamSource.Mjpeg("http://10.0.0.5:8080/video.mjpg"))
    private var sent: ByteArray? = null
    private var asked = 0
    private val isapiCalls = mutableListOf<String>()
    private val isapiSessions = mutableListOf<String>()
    private val counting = Mutex() // The ports are asked at once.

    private fun speakers(status: String?, played: String = """{"error":"false"}""") = DefaultCameraSpeakerRepository(
        CameraHttpDataSource(
            AuthenticatedHttpClients(
                HttpClient(
                    MockEngine { request ->
                        if (request.url.encodedPath.endsWith("status.json")) counting.withLock { asked++ }
                        when {
                            request.url.encodedPath.endsWith("status.json") && request.url.port == 8080 && status != null -> respond(status)
                            request.url.encodedPath.endsWith("speaker.sh") -> {
                                sent = (request.body as ByteArrayContent).bytes()
                                respond(played)
                            }
                            else -> respondError(HttpStatusCode.NotFound)
                        }
                    },
                ),
            ),
        ),
        connector = null,
        Dispatchers.Default,
    )

    /** A camera that speaks only Hikvision's ISAPI: no yi-hack, and no back channel without a connector. */
    private fun hikvision(sendStatus: HttpStatusCode = HttpStatusCode.OK, session: String? = null) = DefaultCameraSpeakerRepository(
        CameraHttpDataSource(
            AuthenticatedHttpClients(
                HttpClient(
                    MockEngine { request ->
                        val path = request.url.encodedPath
                        val audio = "/ISAPI/System/TwoWayAudio/channels"
                        when {
                            path == audio && request.url.port == 8080 -> respond(
                                "<TwoWayAudioChannelList><TwoWayAudioChannel><id>1</id>" +
                                    "<audioCompressionType>G.711ulaw</audioCompressionType></TwoWayAudioChannel></TwoWayAudioChannelList>",
                            )
                            path.startsWith("$audio/1/") -> {
                                val call = path.substringAfterLast('/')
                                counting.withLock {
                                    isapiCalls += call
                                    request.url.parameters["sessionId"]?.let { isapiSessions += it }
                                }
                                when (call) {
                                    "audioData" -> {
                                        sent = (request.body as ByteArrayContent).bytes()
                                        respondError(sendStatus).takeIf { !sendStatus.isSuccess() } ?: respond("")
                                    }
                                    "open" -> respond(session?.let { "<TwoWayAudioSession><sessionId>$it</sessionId></TwoWayAudioSession>" } ?: "")
                                    else -> respond("")
                                }
                            }
                            else -> respondError(HttpStatusCode.NotFound)
                        }
                    },
                ),
            ),
        ),
        connector = null,
        Dispatchers.Default,
    )

    @Test
    fun recognisesYiHackAndPlaysOnIt() = runTest {
        val repository = speakers("""{"name":"yi-hack-mstar","fw_version":"0.5.8"}""")
        val speaker = withContext(Dispatchers.Default) { repository.find(camera) }
        assertEquals(CameraSpeaker.YiHack("http://10.0.0.5:8080"), speaker)

        repository.play(camera, speaker!!, byteArrayOf(1, 2))
        assertContentEquals(byteArrayOf(1, 2, 1, 2), sent)
    }

    @Test
    fun aCameraIsOnlyAskedOnce() = runTest {
        val repository = speakers(null)
        withContext(Dispatchers.Default) { repeat(3) { repository.find(camera) } }
        assertEquals(2, asked) // Its two usual ports, the first time.
    }

    /** The speaker is looked for where ONVIF was found, so what was found at one address isn't kept for another. */
    @Test
    fun aCameraWithAnotherOnvifAddressIsAskedAgain() = runTest {
        val repository = speakers("""{"name":"yi-hack-mstar","fw_version":"0.5.8"}""")
        fun at(host: String) = camera.copy(source = StreamSource.Rtsp("rtsp://10.0.0.5/live"), onvif = OnvifBinding("http://$host/onvif/device_service", "main", supportsPtz = false))
        withContext(Dispatchers.Default) {
            assertEquals(CameraSpeaker.YiHack("http://192.0.2.5:8080"), repository.find(at("192.0.2.5")))
            assertEquals(CameraSpeaker.YiHack("http://192.0.2.9:8080"), repository.find(at("192.0.2.9")))
        }
    }

    @Test
    fun yiHackGetsTwiceTheSamples() {
        val clip = byteArrayOf(0, 1, 0, 3, 0, -1)
        assertContentEquals(
            byteArrayOf(0, 1, 0, 2, 0, 3, 0, 1, 0, -1, 0, -1),
            DefaultCameraSpeakerRepository.twiceTheSamples(clip),
        )
    }

    @Test
    fun recognisesHikvisionIsapiAndSendsMuLaw() = runTest {
        val repository = hikvision()
        val speaker = withContext(Dispatchers.Default) { repository.find(camera) }
        assertEquals(CameraSpeaker.Isapi("http://10.0.0.5:8080", "1"), speaker)

        // Silence, which μ-law writes as 0xFF.
        repository.play(camera, speaker!!, byteArrayOf(0, 0, 0, 0))
        assertContentEquals(byteArrayOf(-1, -1), sent)
        assertEquals(listOf("open", "audioData", "close"), isapiCalls)
    }

    @Test
    fun aRefusedIsapiClipStillClosesTheChannel() = runTest {
        val repository = hikvision(sendStatus = HttpStatusCode.Forbidden)
        val speaker = CameraSpeaker.Isapi("http://10.0.0.5:8080", "1")
        assertFailsWith<IllegalStateException> { repository.play(camera, speaker, byteArrayOf(0, 0)) }
        assertEquals(listOf("open", "audioData", "close"), isapiCalls)
    }

    @Test
    fun anIsapiSessionIsCarriedToTheOtherCalls() = runTest {
        val repository = hikvision(session = "42")
        val speaker = CameraSpeaker.Isapi("http://10.0.0.5:8080", "1")
        repository.play(camera, speaker, byteArrayOf(0, 0))
        assertEquals(listOf("42", "42"), isapiSessions)
    }

    @Test
    fun anotherCameraHasNoSpeaker() = runTest {
        assertNull(withContext(Dispatchers.Default) { speakers("""{"name":"something else"}""").find(camera) })
    }

    @Test
    fun aRefusalIsAFailure() = runTest {
        val repository = speakers(null, played = """{"error":"true","description":"Audio input is not available"}""")
        assertFailsWith<IllegalStateException> { repository.play(camera, CameraSpeaker.YiHack("http://10.0.0.5"), byteArrayOf(1)) }
    }

    @Test
    fun looksWhereTheCameraSaidThenOnTheUsualPorts() {
        val onvif = camera.copy(
            source = StreamSource.Rtsp("rtsp://10.0.0.5:8554/ch0_0.h264"),
            onvif = OnvifBinding("http://10.0.0.5:81/onvif/device_service", "main", false),
        )
        assertEquals(listOf("http://10.0.0.5:81", "http://10.0.0.5", "http://10.0.0.5:8080"), DefaultCameraSpeakerRepository.webInterfaces(onvif))
    }

    @Test
    fun aSecureCameraIsOnlyLookedForOverHttps() {
        val secure = camera.copy(
            source = StreamSource.Rtsp("rtsps://192.0.2.5:7441/live"),
            onvif = OnvifBinding("http://192.0.2.5:81/onvif/device_service", "main", false),
        )
        assertEquals(listOf("https://192.0.2.5"), DefaultCameraSpeakerRepository.webInterfaces(secure))
    }

    @Test
    fun aCameraOnHttpsKeepsItsOwnPort() {
        val secure = camera.copy(source = StreamSource.Snapshot("https://192.0.2.5:8443/snap.jpg"))
        assertEquals(listOf("https://192.0.2.5:8443", "https://192.0.2.5"), DefaultCameraSpeakerRepository.webInterfaces(secure))
    }

    @Test
    fun aCameraFoundOverHttpsOnvifIsOnlyLookedForOverHttps() {
        val found = camera.copy(
            source = StreamSource.Rtsp("rtsp://192.0.2.5:554/stream1"),
            onvif = OnvifBinding("https://192.0.2.5:8443/onvif/device_service", "main", false),
        )
        assertEquals(listOf("https://192.0.2.5:8443", "https://192.0.2.5"), DefaultCameraSpeakerRepository.webInterfaces(found))
    }
}
