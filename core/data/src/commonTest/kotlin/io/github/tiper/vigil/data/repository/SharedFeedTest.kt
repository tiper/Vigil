package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.network.NetworkChanges
import io.github.tiper.vigil.data.remote.AuthenticatedHttpClients
import io.github.tiper.vigil.data.remote.CameraHttpDataSource
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.stream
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
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource

/** How one connection is shared by a camera's viewers, and let go once nobody watches. */
@OptIn(ExperimentalCoroutinesApi::class)
class SharedFeedTest {
    private var requests = 0
    private val camera = Camera(CameraId("1"), "Door", StreamSource.Mjpeg("http://192.0.2.30/video.mjpg"))

    /** An MJPEG camera that sends a picture every 100 ms. */
    private fun TestScope.feeds(): DefaultCameraFeedRepository {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val engine = MockEngine(
            MockEngineConfig().apply {
                this.dispatcher = dispatcher
                addHandler {
                    requests++
                    val body = ByteChannel(autoFlush = true)
                    backgroundScope.launch(dispatcher) {
                        while (true) {
                            body.writeFully(PART)
                            delay(100)
                        }
                    }
                    respond(body, HttpStatusCode.OK, headersOf("Content-Type", "multipart/x-mixed-replace; boundary=b"))
                }
            },
        )
        return DefaultCameraFeedRepository(CameraHttpDataSource(AuthenticatedHttpClients(HttpClient(engine))), null, dispatcher, NetworkChanges { emptyFlow() }, testTimeSource)
    }

    /** Watches [camera], counting the pictures it gets. */
    private fun TestScope.watch(feeds: DefaultCameraFeedRepository, pictures: IntArray): Job =
        backgroundScope.launch(StandardTestDispatcher(testScheduler)) {
            feeds.frames(camera).collect { if (it is CameraFeed.Frame) pictures[0]++ }
        }

    @Test
    fun aFeedNobodyWatchesIsLetGoOnceItsConnectionCloses() = runTest {
        val feeds = feeds()
        val viewer = watch(feeds, IntArray(1))
        advanceTimeBy(1.seconds)
        viewer.cancel()
        advanceTimeBy(14.seconds)
        assertEquals(1, feeds.sharedStreams.size)
        advanceTimeBy(2.seconds)
        assertEquals(emptySet(), feeds.sharedStreams)
    }

    @Test
    fun aViewerAfterTheFeedWasLetGoGetsPicturesOnANewConnection() = runTest {
        val feeds = feeds()
        val viewer = watch(feeds, IntArray(1))
        advanceTimeBy(1.seconds)
        viewer.cancel()
        advanceTimeBy(20.seconds)
        val pictures = IntArray(1)
        watch(feeds, pictures)
        advanceTimeBy(1.seconds)
        assertTrue(pictures[0] > 0)
        assertEquals(2, requests)
    }

    @Test
    fun aFeedSomeoneIsCountedInOnIsKept() = runTest {
        val feeds = feeds()
        watch(feeds, IntArray(1))
        advanceTimeBy(1.seconds)
        assertFalse(feeds.release(camera.stream))
        assertEquals(setOf(camera.stream), feeds.sharedStreams)
    }

    @Test
    fun aFeedNobodyIsCountedInOnIsLetGo() = runTest {
        val feeds = feeds()
        val viewer = watch(feeds, IntArray(1))
        advanceTimeBy(1.seconds)
        viewer.cancel()
        advanceTimeBy(1.seconds)
        assertTrue(feeds.release(camera.stream))
        assertEquals(emptySet(), feeds.sharedStreams)
    }

    @Test
    fun aCollectorCountedInAsSharingStopsKeepsItGoing() = runTest(UnconfinedTestDispatcher()) {
        var late: CameraFeed? = null
        lateinit var shared: SharedFlow<CameraFeed>
        shared = flow {
            emit(CameraFeed.Frame(JPEG))
            awaitCancellation()
        }.shareSinceKeyframe(backgroundScope, replay = 1) {
            backgroundScope.launch(start = CoroutineStart.UNDISPATCHED) { late = shared.first() }
            false
        }
        launch { shared.first() }.join()
        testScheduler.advanceTimeBy(16_000)
        testScheduler.runCurrent()
        assertTrue(late is CameraFeed.Frame)
    }

    private companion object {
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0xFF.toByte(), 0xD9.toByte())
        val PART = "--b\r\nContent-Type: image/jpeg\r\nContent-Length: ${JPEG.size}\r\n\r\n".encodeToByteArray() + JPEG + "\r\n".encodeToByteArray()
    }
}
