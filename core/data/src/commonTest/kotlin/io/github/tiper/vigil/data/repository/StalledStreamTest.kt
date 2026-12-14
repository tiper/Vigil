package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.network.NetworkChanges
import io.github.tiper.vigil.data.remote.AuthenticatedHttpClients
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.github.tiper.vigil.domain.diagnostics.FeedJournal
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.rtsp.RtspConnector
import io.github.tiper.vigil.rtsp.RtspException
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeFully
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource

/** What a feed does when pictures stop coming on a connection that stays open, and when the network changes. */
@OptIn(ExperimentalCoroutinesApi::class)
class StalledStreamTest {
    private val network = MutableSharedFlow<Unit>()
    private var requests = 0
    private var connections = 0

    /** What the feed sent, each with the time it came, in milliseconds of the test's clock. */
    private val seen = ArrayList<Pair<Long, String>>()

    /**
     * An MJPEG camera that sends a picture every 100 ms: [pictures] of them on each connection,
     * then nothing, keeping the connection open; then all it has after [silence], if given.
     */
    private fun TestScope.feeds(pictures: Int = Int.MAX_VALUE, silence: Duration? = null, rtsp: RtspConnector? = null): DefaultCameraFeedRepository {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = MockEngine(
            MockEngineConfig().apply {
                this.dispatcher = dispatcher
                addHandler { request ->
                    if (request.url.encodedPath.endsWith(".jpg")) return@addHandler respond(JPEG, HttpStatusCode.OK, headersOf("Content-Type", "image/jpeg"))
                    requests++
                    val body = ByteChannel(autoFlush = true)
                    backgroundScope.launch(dispatcher) {
                        var sent = 0
                        while (true) {
                            if (sent == pictures) {
                                if (silence == null) awaitCancellation()
                                delay(silence)
                            }
                            body.writeFully(PART)
                            sent++
                            delay(100)
                        }
                    }
                    respond(body, HttpStatusCode.OK, headersOf("Content-Type", "multipart/x-mixed-replace; boundary=b"))
                }
            },
        )
        return DefaultCameraFeedRepository(CameraHttpDataSource(AuthenticatedHttpClients(HttpClient(engine))), rtsp, dispatcher, NetworkChanges { network }, testTimeSource)
    }

    private fun TestScope.watch(feeds: DefaultCameraFeedRepository, source: StreamSource) {
        backgroundScope.launch(StandardTestDispatcher(testScheduler)) {
            feeds.frames(Camera(CameraId("1"), "Door", source)).collect { item ->
                val said = when (item) {
                    is CameraFeed.Frame -> "picture"
                    is CameraFeed.Failed -> "failed ${item.failure}"
                    else -> item.toString()
                }
                // Pictures in a row are one line: what matters is when they start and stop.
                if (said != "picture" || seen.lastOrNull()?.second != "picture") seen += testScheduler.currentTime to said
            }
        }
    }

    private val mjpeg = StreamSource.Mjpeg("http://192.0.2.30/video.mjpg")
    private val rtsp = StreamSource.Rtsp("rtsp://192.0.2.30/live")

    @Test
    fun aStreamWhosePicturesStopIsSaidToHaveStalledThenConnectedAgain() = runTest {
        watch(feeds(pictures = 3), mjpeg)
        advanceTimeBy(10.seconds)
        // The last picture at 200 ms: stalled 2.5 s later, dropped 6 s after it, and a new
        // connection after the first wait, as it hadn't played long enough to try at once.
        assertEquals(
            listOf(0L to "Connecting", 0L to "picture", 2_700L to "Stalled", 6_200L to "failed Dropped", 7_200L to "Connecting", 7_200L to "picture", 9_900L to "Stalled"),
            seen,
        )
        assertEquals(2, requests)
    }

    @Test
    fun aCameraThatStallsOnEveryConnectionIsTriedLessOften() = runTest {
        watch(feeds(pictures = 3), mjpeg)
        advanceTimeBy(26.seconds)
        // Dropped 6 s after each last picture, then 1, 2 and 4 s of waiting, as for any failure.
        assertEquals(listOf(0L, 7_200L, 15_400L, 25_600L), seen.filter { it.second == "Connecting" }.map { it.first })
    }

    @Test
    fun aCameraThatStallsAfterPlayingAWhileIsConnectedAgainAtOnce() = runTest {
        watch(feeds(pictures = 120), mjpeg)
        advanceTimeBy(20.seconds)
        // Twelve seconds of pictures, the last at 11.9 s: dropped 6 s later, and straight back.
        assertEquals(listOf(0L, 17_900L), seen.filter { it.second == "Connecting" }.map { it.first })
    }

    @Test
    fun aStreamThatPicksUpAgainIsLiveOnTheSameConnection() = runTest {
        watch(feeds(pictures = 3, silence = 4.seconds), mjpeg)
        advanceTimeBy(8.seconds)
        assertEquals(listOf(0L to "Connecting", 0L to "picture", 2_700L to "Stalled", 4_300L to "picture"), seen)
        assertEquals(1, requests)
    }

    @Test
    fun aSnapshotCameraIsStalledOnlyPastItsOwnInterval() = runTest {
        watch(feeds(), StreamSource.Snapshot("http://192.0.2.30/still.jpg", refreshInterval = 5.seconds))
        advanceTimeBy(12.seconds)
        assertEquals(listOf(0L to "Connecting", 0L to "picture"), seen)
    }

    @Test
    fun aConnectionUnderWayStartsAgainWhenTheNetworkChanges() = runTest {
        // A camera on a network this device has just left: nothing ever answers.
        watch(feeds(rtsp = RtspConnector { _, _, _, _ -> connections++; awaitCancellation() }), rtsp)
        advanceTimeBy(1.seconds)
        network.emit(Unit)
        advanceTimeBy(1.seconds)
        // Rather than waiting out the 10 seconds a silent camera is given.
        assertEquals(2, connections)
    }

    @Test
    fun aFeedWaitingToTryAgainTriesAtOnceWhenTheNetworkChanges() = runTest {
        watch(feeds(rtsp = RtspConnector { _, _, _, _ -> connections++; throw RtspException("No route", RtspException.Reason.Unreachable) }), rtsp)
        // Tried at 0, 1, 3 and 7 s; the next would be at 12.
        advanceTimeBy(8.seconds)
        assertEquals(4, connections)
        network.emit(Unit)
        advanceTimeBy(1.seconds)
        assertEquals(5, connections)
    }

    @Test
    fun aBurstOfNetworkChangesIsOneMove() = runTest {
        watch(feeds(rtsp = RtspConnector { _, _, _, _ -> connections++; awaitCancellation() }), rtsp)
        advanceTimeBy(1.seconds)
        // One change of network says so several times over.
        repeat(4) {
            network.emit(Unit)
            advanceTimeBy(100.milliseconds)
        }
        advanceTimeBy(1.seconds)
        assertEquals(2, connections)
    }

    @Test
    fun aMoveIsSaidOnceInTheFeedJournal() = runTest {
        val before = journaledMoves()
        watch(feeds(rtsp = RtspConnector { _, _, _, _ -> connections++; awaitCancellation() }), rtsp)
        advanceTimeBy(1.seconds)
        repeat(4) {
            network.emit(Unit)
            advanceTimeBy(100.milliseconds)
        }
        advanceTimeBy(1.seconds)
        assertEquals(before + 1, journaledMoves())
    }

    /** Moves in the shared journal so far, other tests' included: a line, or a line that says how many times. */
    private fun journaledMoves() = FeedJournal.shared.lines().filter { "moved to another network" in it }
        .sumOf { line -> Regex(", (\\d+) times").find(line)?.groupValues?.get(1)?.toInt() ?: 1 }

    @Test
    fun aStreamThatKeepsPlayingIsLeftAloneWhenTheNetworkChanges() = runTest {
        watch(feeds(), mjpeg)
        advanceTimeBy(3.seconds)
        network.emit(Unit)
        advanceTimeBy(3.seconds)
        assertEquals(listOf(0L to "Connecting", 0L to "picture"), seen)
        assertEquals(1, requests)
    }

    @Test
    fun aStalledStreamConnectsAgainAtOnceWhenTheNetworkChanges() = runTest {
        watch(feeds(pictures = 3), mjpeg)
        advanceTimeBy(3.seconds)
        network.emit(Unit)
        advanceTimeBy(1.seconds)
        assertEquals(listOf(0L to "Connecting", 0L to "picture", 2_700L to "Stalled", 3_500L to "failed Dropped", 3_500L to "Connecting", 3_500L to "picture"), seen)
        assertEquals(2, requests)
    }

    @Test
    fun aScreenOpenedOnAStalledCameraShowsItsLastPictureAndThatItStalled() = runTest {
        val feeds = feeds(pictures = 3)
        watch(feeds, mjpeg)
        advanceTimeBy(4.seconds)
        val late = ArrayList<String>()
        backgroundScope.launch(StandardTestDispatcher(testScheduler)) {
            feeds.frames(Camera(CameraId("1"), "Door", mjpeg)).collect { late += if (it is CameraFeed.Frame) "picture" else it.toString() }
        }
        advanceTimeBy(1.seconds)
        assertEquals(listOf("picture", "Stalled"), late)
    }

    @Test
    fun aLateViewerOfAStalledCameraGetsItsLastPictureAndThatItStalled() = runTest(UnconfinedTestDispatcher()) {
        val picture = CameraFeed.Frame(JPEG)
        val upstream = MutableSharedFlow<CameraFeed>()
        val shared = upstream.shareSinceKeyframe(backgroundScope, replay = DefaultCameraFeedRepository.PICTURE_REPLAY)
        backgroundScope.launch { shared.collect() }
        upstream.emit(CameraFeed.Connecting)
        upstream.emit(picture)
        upstream.emit(CameraFeed.Stalled)
        assertEquals(listOf(picture, CameraFeed.Stalled), shared.replayCache)
        // A new picture is all there is to say again.
        upstream.emit(picture)
        assertEquals(listOf<CameraFeed>(picture), shared.replayCache)
    }

    private companion object {
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())
        val PART = "--b\r\nContent-Type: image/jpeg\r\nContent-Length: ${JPEG.size}\r\n\r\n".encodeToByteArray() + JPEG + "\r\n".encodeToByteArray()
    }
}
