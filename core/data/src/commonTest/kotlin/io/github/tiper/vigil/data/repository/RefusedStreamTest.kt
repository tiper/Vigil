package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.network.NetworkChanges
import io.github.tiper.vigil.data.remote.AuthenticatedHttpClients
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.rtsp.RtspConnector
import io.github.tiper.vigil.rtsp.RtspTransport
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

/** What a feed says of a camera that answers, and won't give its stream. */
class RefusedStreamTest {
    private var connections = 0

    /** A camera that answers every RTSP request with [status], and HTTP ones with [http]. */
    private fun feeds(status: Int, http: MockRequestHandler = { respondError(HttpStatusCode.fromValue(status)) }) = DefaultCameraFeedRepository(
        CameraHttpDataSource(AuthenticatedHttpClients(HttpClient(MockEngine(http)))),
        RtspConnector { _, _, _, _ ->
            connections++
            object : RtspTransport {
                private val answers = Channel<ByteArray>(Channel.UNLIMITED)

                override suspend fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                    answers.receiveCatching().getOrNull()?.also { it.copyInto(buffer, offset) }?.size ?: -1

                override suspend fun write(bytes: ByteArray) {
                    val sequence = bytes.decodeToString().substringAfter("CSeq: ").substringBefore("\r\n")
                    answers.send("RTSP/1.0 $status No\r\nCSeq: $sequence\r\n\r\n".encodeToByteArray())
                }

                override fun close() {
                    answers.close()
                }
            }
        },
        Dispatchers.Default,
        NetworkChanges.None,
    )

    private suspend fun DefaultCameraFeedRepository.failure(source: StreamSource) =
        frames(Camera(CameraId("1"), "Door", source)).filterIsInstance<CameraFeed.Failed>().first().failure

    private val rtsp = StreamSource.Rtsp("rtsp://192.0.2.20/live")
    private val still = StreamSource.Snapshot("http://192.0.2.20/still.jpg")

    @Test
    fun onlyAWrongPasswordIsCalledOne() = runTest {
        val expected = mapOf(
            401 to FeedFailure.WrongPassword,
            403 to FeedFailure.NotAllowed,
            404 to FeedFailure.NotFound,
            503 to FeedFailure.Busy,
            500 to FeedFailure.Dropped,
        )
        assertEquals(expected, expected.mapValues { (status, _) -> feeds(status).failure(rtsp) })
        assertEquals(expected, expected.mapValues { (status, _) -> feeds(status).failure(still) })
        assertEquals(FeedFailure.Busy, feeds(453).failure(rtsp))
    }

    @Test
    fun aStillTooLargeToHoldIsACameraFault() = runTest {
        assertEquals(FeedFailure.Dropped, feeds(200) { respond(ByteArray(9 * 1024 * 1024)) }.failure(still))
    }

    @Test
    fun aUserTheCameraWontLetWatchIsNotSentAgainAndAgain() = runTest {
        val feeds = feeds(403)
        repeat(3) { assertEquals(FeedFailure.NotAllowed, feeds.failure(rtsp)) }
        assertEquals(1, connections)
    }
}
