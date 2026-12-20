package io.github.tiper.vigil.data.rtsp

import io.github.tiper.vigil.data.repository.shareSinceKeyframe
import io.github.tiper.vigil.data.repository.withVideoBacklog
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.video.VideoFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

class RtspTest {
    @Test
    fun theLogShowsAStreamsPathWithPlaceholdersOrNotAtAll() {
        val credentials = Credentials("operator", "Gr8&c/m#1")
        assertEquals("/user={user}_password={password}_channel=1", shownPath("rtsp://192.0.2.5/user=operator_password=Gr8&c/m#1_channel=1", credentials))
        assertEquals("/live?pwd={password}", shownPath("rtsp://192.0.2.5/live?pwd=Gr8&c/m#1", credentials))
        // A password Vigil can't tell the end of.
        assertNull(shownPath("rtsp://192.0.2.5/user=admin_password=ab_cd_channel=1", null))
    }

    @Test
    fun playbackUrlEmbedsEncodedCredentials() {
        assertEquals(
            "rtsp://admin:p%40ss%3A1@10.0.0.5:554/stream1",
            rtspPlaybackUrl("rtsp://10.0.0.5:554/stream1", Credentials("admin", "p@ss:1")),
        )
        assertEquals("rtsp://me:pw@10.0.0.5/live", rtspPlaybackUrl("rtsp://me:pw@10.0.0.5/live", Credentials("admin", "x")))
        assertEquals("rtsp://10.0.0.5/live", rtspPlaybackUrl("rtsp://10.0.0.5/live", null))
    }

    @Test
    fun slowCollectorSkipsToTheNextKeyframe() = runTest {
        val release = CompletableDeferred<Unit>()
        val frames = listOf(true, false, false, false, false, true, false).mapIndexed { i, key ->
            CameraFeed.Video(VideoFrame(emptyList(), i.toLong(), key))
        }
        val received = ArrayList<Long>()
        val job = launch {
            flow {
                frames.forEach { emit(it) }
            }.withVideoBacklog(capacity = 2).collect {
                release.await()
                received += (it as CameraFeed.Video).frame.timestamp
            }
        }
        testScheduler.advanceUntilIdle()
        release.complete(Unit)
        job.join()
        // The collector holds 0, 1 and 2 fill the queue, 3 overflows: 1–4 are dropped until keyframe 5.
        assertEquals(listOf(0L, 5L, 6L), received)
    }

    private fun video(timestamp: Long, keyframe: Boolean) = CameraFeed.Video(VideoFrame(emptyList(), timestamp, keyframe))

    private val CameraFeed.timestamp get() = (this as CameraFeed.Video).frame.timestamp

    @Test
    fun aLateCollectorStartsAtTheLatestKeyframe() = runTest(UnconfinedTestDispatcher()) {
        val shared = flow {
            listOf(true, false, false, true, false).forEachIndexed { i, key -> emit(video(i.toLong(), key)) }
            awaitCancellation()
        }.shareSinceKeyframe(backgroundScope, replay = 10)
        backgroundScope.launch { shared.collect() }

        assertEquals(listOf(3L, 4L), shared.replayCache.map { it.timestamp })
        assertEquals(listOf(3L, 4L), shared.take(2).toList().map { it.timestamp })
    }

    @Test
    fun aLateCollectorGetsTheCurrentStatus() = runTest(UnconfinedTestDispatcher()) {
        val failed = CameraFeed.Failed(FeedFailure.Dropped)
        val upstream = MutableSharedFlow<CameraFeed>()
        val shared = upstream.shareSinceKeyframe(backgroundScope, replay = 10)
        backgroundScope.launch { shared.collect() }

        upstream.emit(CameraFeed.Connecting)
        upstream.emit(failed)
        upstream.emit(CameraFeed.Connecting)
        assertEquals(listOf<CameraFeed>(CameraFeed.Connecting), shared.replayCache)

        // Reconnecting keeps the last picture: only the status comes after it.
        upstream.emit(video(0, true))
        upstream.emit(failed)
        assertEquals(2, shared.replayCache.size)
        assertEquals(0L, shared.replayCache.first().timestamp)
        assertEquals(failed, shared.replayCache.last())
    }

    @Test
    fun theConnectionClosesFifteenSecondsAfterTheLastCollector() = runTest(UnconfinedTestDispatcher()) {
        var connections = 0
        var closed = 0
        val shared = flow {
            connections++
            try {
                emit(video(0, true))
                awaitCancellation()
            } finally {
                closed++
            }
        }.shareSinceKeyframe(backgroundScope, replay = 10)

        val first = launch { shared.collect() }
        first.cancelAndJoin()
        testScheduler.advanceTimeBy(14_999)
        testScheduler.runCurrent()
        assertEquals(0, closed)

        // Back in time: the same connection, and a picture straight away.
        assertEquals(0L, shared.first().timestamp)
        assertEquals(1, connections)

        testScheduler.advanceTimeBy(15_001)
        testScheduler.runCurrent()
        assertEquals(1, closed)
        assertEquals(emptyList(), shared.replayCache)
    }
}
