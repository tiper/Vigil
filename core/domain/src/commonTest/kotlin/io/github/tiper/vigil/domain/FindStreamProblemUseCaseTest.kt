package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.domain.repository.CameraFeedRepository
import io.github.tiper.vigil.domain.usecase.FindStreamProblemUseCase
import io.github.tiper.vigil.video.VideoFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest

class FindStreamProblemUseCaseTest {
    private val video = CameraFeed.Video(VideoFrame(emptyList(), 0, isKeyframe = true))

    /** What's wrong with a camera whose stream does [feed], each a second after the last, and then no more. */
    private suspend fun problem(vararg feed: CameraFeed, source: StreamSource = StreamSource.Rtsp("rtsp://192.0.2.20/live")): FeedFailure? =
        FindStreamProblemUseCase(Feeds(flow {
            feed.forEach {
                emit(it)
                delay(1000)
            }
            awaitCancellation()
        }))(Camera(CameraId("1"), "Door", source))

    @Test
    fun aStreamThatPlaysHasNone() = runTest {
        assertNull(problem(CameraFeed.Connecting, video))
        assertNull(problem(CameraFeed.PlatformPlayback("rtsp://192.0.2.20/live")))
        assertEquals(1000, currentTime)
    }

    @Test
    fun oneThatPlaysOnASecondTryHasNone() = runTest {
        assertNull(problem(CameraFeed.Connecting, CameraFeed.Failed(FeedFailure.Busy), CameraFeed.Connecting, video))
    }

    @Test
    fun aRefusalIsSaidAtOnce() = runTest {
        assertEquals(FeedFailure.WrongPassword, problem(CameraFeed.Failed(FeedFailure.WrongPassword)))
        assertEquals(FeedFailure.NotFound, problem(CameraFeed.Failed(FeedFailure.NotFound)))
        assertEquals(0, currentTime)
    }

    @Test
    fun oneThatKeepsFailingIsSaidInTheEnd() = runTest {
        assertEquals(FeedFailure.Dropped, problem(CameraFeed.Failed(FeedFailure.Dropped), CameraFeed.Connecting))
        assertEquals(FeedFailure.Unreachable, problem(CameraFeed.Connecting))
    }

    @Test
    fun picturesAreTheirOwnProof() = runTest {
        assertNull(problem(CameraFeed.Failed(FeedFailure.NotFound), source = StreamSource.Mjpeg("http://192.0.2.20/video")))
    }

    private class Feeds(private val feed: Flow<CameraFeed>) : CameraFeedRepository {
        override fun frames(camera: Camera): Flow<CameraFeed> = feed
        override fun encodedFrames(camera: Camera): Flow<CameraFeed> = feed
        override fun retry(camera: Camera) = Unit
        override fun stats(camera: Camera): Flow<StreamStats?> = emptyFlow()
        override fun audio(camera: Camera): Flow<AudioChunk> = emptyFlow()
    }
}
