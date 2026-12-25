package io.github.tiper.vigil.data.network

import io.github.tiper.vigil.data.di.DataProviders
import io.github.tiper.vigil.data.remote.AuthenticatedHttpClients
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.github.tiper.vigil.data.repository.DefaultCameraFeedRepository
import io.github.tiper.vigil.data.repository.DefaultRtspProbeRepository
import io.github.tiper.vigil.data.rtsp.KtorRtspConnector
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.RtspProbeResult
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.service.KeyframeDecoder
import io.github.tiper.vigil.rtsp.RtspException
import io.github.tiper.vigil.video.VideoFrame
import io.ktor.client.request.get
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLHandshakeException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking

/** Against this machine's own closed port and a name that can't exist (RFC 6761): no camera needed. */
class ConnectFailureTest {
    private val connector = KtorRtspConnector(Dispatchers.IO)
    private val http = DataProviders.provideHttpClient()

    @Test
    fun aClosedPortRefusesRtsp() = runBlocking {
        val failure = assertFailsWith<RtspException> { connector.connect("127.0.0.1", CLOSED_PORT, secure = false, certificate = null) }
        assertEquals(RtspException.Reason.Refused, failure.reason)
        assertEquals(FeedFailure.Refused, failure.connectFailure())
    }

    @Test
    fun aCertificateNobodyVouchesForIsUntrusted() {
        assertEquals(FeedFailure.Untrusted, RtspException.untrusted("ab12").connectFailure())
    }

    @Test
    fun aClosedPortRefusesRtspOverTls() = runBlocking {
        val failure = assertFailsWith<RtspException> { connector.connect("127.0.0.1", CLOSED_PORT, secure = true, certificate = null) }
        assertEquals(RtspException.Reason.Refused, failure.reason)
    }

    @Test
    fun aNameNobodyKnowsIsNoRtspHost() = runBlocking {
        val failure = assertFailsWith<RtspException> { connector.connect("camera.invalid", 554, secure = false, certificate = null) }
        assertEquals(RtspException.Reason.UnknownHost, failure.reason)
    }

    @Test
    fun aClosedPortRefusesHttp() = runBlocking {
        val failure = assertFailsWith<Exception> { http.get("http://127.0.0.1:$CLOSED_PORT/video") }
        assertEquals(FeedFailure.Refused, failure.connectFailure())
    }

    @Test
    fun aNameNobodyKnowsIsNoHttpHost() = runBlocking {
        val failure = assertFailsWith<Exception> { http.get("http://camera.invalid/video") }
        assertEquals(FeedFailure.UnknownHost, failure.connectFailure())
    }

    @Test
    fun aCameraFeedSaysWhyThereIsNoConnection() = runBlocking {
        val feeds = DefaultCameraFeedRepository(CameraHttpDataSource(AuthenticatedHttpClients(http)), connector, Dispatchers.IO, NetworkChanges.None)
        suspend fun failure(source: StreamSource) =
            feeds.frames(Camera(CameraId(source.url), "Test", source)).filterIsInstance<CameraFeed.Failed>().first()

        assertEquals(CameraFeed.Failed(FeedFailure.Refused), failure(StreamSource.Rtsp("rtsp://127.0.0.1:$CLOSED_PORT/live")))
        assertEquals(CameraFeed.Failed(FeedFailure.Refused), failure(StreamSource.Mjpeg("http://127.0.0.1:$CLOSED_PORT/video")))
        assertEquals(CameraFeed.Failed(FeedFailure.Refused), failure(StreamSource.Snapshot("http://127.0.0.1:$CLOSED_PORT/snapshot.jpg")))
        assertEquals(CameraFeed.Failed(FeedFailure.UnknownHost), failure(StreamSource.Rtsp("rtsp://camera.invalid/live")))
        assertEquals(CameraFeed.Failed(FeedFailure.UnknownHost), failure(StreamSource.Mjpeg("http://camera.invalid/video")))
    }

    @Test
    fun aProbeSaysWhyThereIsNoConnection() = runBlocking {
        val probes = DefaultRtspProbeRepository(connector, Dispatchers.IO, NoKeyframes)
        assertEquals(FeedFailure.Refused, (probes.probe("rtsp://127.0.0.1:$CLOSED_PORT/live", null) as RtspProbeResult.Unreachable).failure)
        assertEquals(FeedFailure.UnknownHost, (probes.probe("rtsp://camera.invalid/live", null) as RtspProbeResult.Unreachable).failure)
    }

    private object NoKeyframes : KeyframeDecoder {
        override val isAvailable = false
        override suspend fun jpeg(keyframe: VideoFrame): ByteArray? = null
    }

    @Test
    fun whatTheSocketSaysIsFoundUnderWhatWrapsIt() {
        assertEquals(FeedFailure.Refused, Exception("Failed to connect to /10.0.0.5:80", ConnectException("Connection refused")).connectFailure())
        assertEquals(FeedFailure.Refused, ConnectException("failed to connect to /10.0.0.5 (port 80): connect failed: ECONNREFUSED (Connection refused)").connectFailure())
        assertEquals(FeedFailure.Unreachable, ConnectException("Network is unreachable").connectFailure())
        assertEquals(FeedFailure.Unreachable, NoRouteToHostException("No route to host").connectFailure())
        assertEquals(FeedFailure.Unreachable, SocketTimeoutException("connect timed out").connectFailure())
        assertEquals(FeedFailure.Untrusted, SSLHandshakeException("PKIX path building failed").connectFailure())
        assertNull(SocketException("Connection reset").connectFailure())
        assertNull(IllegalStateException("anything else").connectFailure())
    }

    @Test
    fun thisMachinesAddressesComeWithTheirPrefixes() {
        val addresses = deviceAddresses()
        assertTrue(addresses.all { Regex("""\d+\.\d+\.\d+\.\d+/\d+""").matches(it) }, addresses.toString())
        assertTrue(addresses.none { it.startsWith("127.") }, addresses.toString())
    }

    private companion object {
        /**
         * tcpmux, which nothing listens on. Not one the system picks: macOS may pick one that a
         * program already has on the loopback address, which then answers.
         */
        const val CLOSED_PORT = 1
    }
}
