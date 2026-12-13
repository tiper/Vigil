package io.github.tiper.vigil.data.network

import io.github.tiper.vigil.data.di.DataProviders
import io.github.tiper.vigil.data.remote.AuthenticatedHttpClients
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.github.tiper.vigil.data.repository.DefaultCameraFeedRepository
import io.github.tiper.vigil.data.rtsp.KtorRtspConnector
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.rtsp.RtspException
import io.ktor.client.request.get
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Against this machine's own closed port and a name that can't exist (RFC 6761): no camera needed. */
class ConnectFailureTest {
    private val connector = KtorRtspConnector(Dispatchers.IO)
    private val http = DataProviders.provideHttpClient()

    @Test
    fun aClosedPortRefusesRtsp() = runBlocking {
        val failure = assertFailsWith<RtspException> { connector.connect("127.0.0.1", CLOSED_PORT, secure = false, certificate = null) }
        assertEquals(RtspException.Reason.Refused, failure.reason, failure.message)
    }

    @Test
    fun aClosedPortRefusesRtspOverTls() = runBlocking {
        val failure = assertFailsWith<RtspException> {
            withTimeout(5.seconds) { connector.connect("127.0.0.1", CLOSED_PORT, secure = true, certificate = null) }
        }
        assertEquals(RtspException.Reason.Refused, failure.reason, failure.message)
    }

    @Test
    fun aNameNobodyKnowsIsNoRtspHost() = runBlocking {
        // Ktor reports a failed lookup with the last socket error, whatever it was.
        runCatching { connector.connect("127.0.0.1", CLOSED_PORT, secure = false, certificate = null) }
        val failure = assertFailsWith<RtspException> { connector.connect("camera.invalid", 554, secure = false, certificate = null) }
        assertEquals(RtspException.Reason.UnknownHost, failure.reason, failure.message)
    }

    @Test
    fun aNameNobodyKnowsIsNoRtspHostOverTls() = runBlocking {
        val failure = assertFailsWith<RtspException> {
            withTimeout(5.seconds) { connector.connect("camera.invalid", 322, secure = true, certificate = null) }
        }
        assertEquals(RtspException.Reason.UnknownHost, failure.reason, failure.message)
    }

    @Test
    fun aClosedPortRefusesHttp() = runBlocking {
        val failure = assertFailsWith<Exception> { http.get("http://127.0.0.1:$CLOSED_PORT/video") }
        assertEquals(FeedFailure.Refused, failure.connectFailure(), failure.toString())
    }

    @Test
    fun aNameNobodyKnowsIsNoHttpHost() = runBlocking {
        val failure = assertFailsWith<Exception> { http.get("http://camera.invalid/video") }
        assertEquals(FeedFailure.UnknownHost, failure.connectFailure(), failure.toString())
    }

    @Test
    fun aCameraFeedSaysWhyThereIsNoConnection() = runBlocking {
        val feeds = DefaultCameraFeedRepository(CameraHttpDataSource(AuthenticatedHttpClients(http)), connector, Dispatchers.IO, NetworkChanges.None)
        suspend fun failure(source: StreamSource) =
            feeds.frames(Camera(CameraId(source.url), "Test", source)).filterIsInstance<CameraFeed.Failed>().first()

        assertEquals(CameraFeed.Failed(FeedFailure.Refused), failure(StreamSource.Rtsp("rtsp://127.0.0.1:$CLOSED_PORT/live")))
        assertEquals(CameraFeed.Failed(FeedFailure.Refused), failure(StreamSource.Mjpeg("http://127.0.0.1:$CLOSED_PORT/video")))
        assertEquals(CameraFeed.Failed(FeedFailure.UnknownHost), failure(StreamSource.Rtsp("rtsp://camera.invalid/live")))
        assertEquals(CameraFeed.Failed(FeedFailure.UnknownHost), failure(StreamSource.Mjpeg("http://camera.invalid/video")))
    }

    @Test
    fun thisMachinesAddressesComeWithTheirPrefixes() {
        val addresses = deviceAddresses()
        assertTrue(addresses.all { Regex("""\d+\.\d+\.\d+\.\d+/\d+""").matches(it) }, addresses.toString())
        assertTrue(addresses.none { it.startsWith("127.") }, addresses.toString())
    }

    private companion object {
        /** tcpmux, which nothing listens on. */
        const val CLOSED_PORT = 1
    }
}
