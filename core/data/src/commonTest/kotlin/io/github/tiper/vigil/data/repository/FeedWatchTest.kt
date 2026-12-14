package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.remote.CameraHttpException
import io.github.tiper.vigil.data.remote.CameraUnreachableException
import io.github.tiper.vigil.domain.diagnostics.FeedEvent
import io.github.tiper.vigil.rtsp.RtspException
import io.github.tiper.vigil.domain.model.FeedFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class FeedWatchTest {
    private val time = TestTimeSource()
    private val events = mutableListOf<FeedEvent>()
    private val watch = FeedWatch("rtsp:554#1a2b", clock = time, record = events::add)

    @Test
    fun saysWhenItConnectsAndWhenTheFirstPictureCame() {
        watch.connecting()
        time += 800.milliseconds
        watch.picture()
        time += 100.milliseconds
        watch.picture()
        assertEquals(
            listOf(FeedEvent.Connecting("rtsp:554#1a2b"), FeedEvent.Connected("rtsp:554#1a2b", 800.milliseconds, attempt = 1)),
            events,
        )
    }

    @Test
    fun retriesAfterAFailureSayOnlyTheFailure() {
        repeat(3) {
            watch.connecting()
            watch.failed(FeedFailure.Unreachable, Exception())
        }
        watch.connecting()
        time += 2.seconds
        watch.picture()
        assertEquals(
            listOf(FeedEvent.Connecting("rtsp:554#1a2b")) +
                List(3) { FeedEvent.Failed("rtsp:554#1a2b", FeedFailure.Unreachable, "Exception") } +
                FeedEvent.Connected("rtsp:554#1a2b", 2.seconds, attempt = 4),
            events,
        )
    }

    @Test
    fun saysWhenNobodyWatchesAnyMore() {
        watch.connecting()
        watch.picture()
        watch.closed()
        assertEquals(FeedEvent.Closed("rtsp:554#1a2b"), events.last())
    }

    @Test
    fun vigilsOwnErrorsAreNamedByWhatTheySayAsTheReleaseBuildRenamesThem() {
        watch.connecting()
        watch.failed(FeedFailure.Busy, RtspException("503 from rtsp://192.0.2.5/live", RtspException.Reason.Busy))
        watch.failed(FeedFailure.NotFound, CameraHttpException(404))
        watch.failed(FeedFailure.Unreachable, CameraUnreachableException(IllegalStateException("192.0.2.5")))
        watch.failed(FeedFailure.Dropped, DefaultCameraFeedRepository.NetworkMoved())
        assertEquals(listOf("RTSP", "HTTP 404", "IllegalStateException", "another network"), events.filterIsInstance<FeedEvent.Failed>().map { it.cause })
    }

    @Test
    fun aGapAViewerWouldNoticeIsSaidWhenThePicturesComeBack() {
        watch.connecting()
        watch.picture()
        time += 1.seconds
        watch.picture()
        time += 5.seconds
        watch.picture()
        assertEquals(FeedEvent.Stalled("rtsp:554#1a2b", 5.seconds), events.last())
        assertEquals(3, events.size)
    }

    @Test
    fun aSnapshotCamerasOwnCadenceIsNoGap() {
        val watch = FeedWatch("http:80#1a2b", cadence = 2.seconds, clock = time, record = events::add)
        watch.connecting()
        watch.picture()
        time += 2.5.seconds
        watch.picture()
        assertEquals(2, events.size)
    }

    @Test
    fun aConnectionThatPlayedSaysHowLongWhenItStops() {
        watch.connecting()
        watch.picture()
        repeat(30) {
            time += 1.seconds
            watch.picture()
        }
        time += 3.seconds
        watch.failed(FeedFailure.Dropped, IllegalStateException())
        watch.connecting()
        assertEquals(
            listOf(
                FeedEvent.Connecting("rtsp:554#1a2b"),
                FeedEvent.Connected("rtsp:554#1a2b", 0.seconds, attempt = 1),
                FeedEvent.Stopped("rtsp:554#1a2b", FeedFailure.Dropped, "IllegalStateException", played = 33.seconds, lastPicture = 3.seconds),
                FeedEvent.Connecting("rtsp:554#1a2b"),
            ),
            events,
        )
    }
}
