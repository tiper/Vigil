package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.OnvifDevice
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.domain.model.SoundSensitivity
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.domain.repository.CameraFeedRepository
import io.github.tiper.vigil.domain.repository.OnvifRepository
import io.github.tiper.vigil.domain.service.KeyframeDecoder
import io.github.tiper.vigil.domain.usecase.TakeCameraPictureUseCase
import io.github.tiper.vigil.video.VideoFrame
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

class TakeCameraPictureUseCaseTest {
    private val jpeg = byteArrayOf(1, 2, 3)
    private val snapshot = byteArrayOf(4, 5, 6)
    private val binding = OnvifBinding("http://camera/onvif/device_service", "main", supportsPtz = false)
    private val rtsp = StreamSource.Rtsp("rtsp://camera/main")
    private val mjpeg = StreamSource.Mjpeg("http://camera/video.mjpg")

    @Test
    fun takesTheFirstFrameOfAFeed() = runTest {
        val feeds = FakeFeeds(flowOf(CameraFeed.Connecting, CameraFeed.Frame(jpeg)))
        assertContentEquals(jpeg, TakeCameraPictureUseCase(feeds, FakeOnvif(snapshot), NoKeyframes)(camera(mjpeg)))
    }

    @Test
    fun usesTheLighterStreamWhenThereIsOne() = runTest {
        val feeds = FakeFeeds(flowOf(CameraFeed.Frame(jpeg)))
        TakeCameraPictureUseCase(feeds, FakeOnvif(snapshot), NoKeyframes)(camera(rtsp).copy(preview = mjpeg))
        assertEquals(listOf<StreamSource>(mjpeg), feeds.watched)
    }

    @Test
    fun anOnvifVideoCameraGivesItsSnapshotWithoutOpeningTheStream() = runTest {
        val feeds = FakeFeeds(emptyFlow())
        val picture = TakeCameraPictureUseCase(feeds, FakeOnvif(snapshot), NoKeyframes)(camera(rtsp).copy(onvif = binding))
        assertContentEquals(snapshot, picture)
        assertEquals(emptyList(), feeds.watched)
    }

    @Test
    fun aVideoCameraWithoutOnvifGivesAKeyframe() = runTest {
        val delta = CameraFeed.Video(VideoFrame(listOf(byteArrayOf(0)), 0, isKeyframe = false))
        val keyframe = CameraFeed.Video(VideoFrame(listOf(byteArrayOf(1)), 1, isKeyframe = true))
        val feeds = FakeFeeds(emptyFlow(), flowOf(delta, keyframe))
        val decoder = object : KeyframeDecoder {
            override val isAvailable = true
            override suspend fun jpeg(keyframe: VideoFrame) = jpeg.takeIf { keyframe.isKeyframe }
        }
        assertContentEquals(jpeg, TakeCameraPictureUseCase(feeds, FakeOnvif(snapshot), decoder)(camera(rtsp)))
    }

    @Test
    fun aFailingVideoCameraDoesNotWaitOutTheTimeout() = runTest {
        val feeds = FakeFeeds(emptyFlow(), flow {
            emit(CameraFeed.Failed(FeedFailure.WrongPassword))
            awaitCancellation()
        })
        val decoder = object : KeyframeDecoder {
            override val isAvailable = true
            override suspend fun jpeg(keyframe: VideoFrame) = jpeg
        }
        assertNull(TakeCameraPictureUseCase(feeds, FakeOnvif(snapshot), decoder)(camera(rtsp)))
        assertEquals(0, testScheduler.currentTime)
    }

    @Test
    fun aVideoCameraWithoutOnvifHasNoPicture() = runTest {
        assertNull(TakeCameraPictureUseCase(FakeFeeds(emptyFlow()), FakeOnvif(snapshot), NoKeyframes)(camera(rtsp)))
    }

    @Test
    fun aFailedFeedFallsBackToOnvif() = runTest {
        val feeds = FakeFeeds(flowOf(CameraFeed.Failed(FeedFailure.Dropped)))
        val picture = TakeCameraPictureUseCase(feeds, FakeOnvif(snapshot), NoKeyframes)(camera(mjpeg).copy(onvif = binding))
        assertContentEquals(snapshot, picture)
    }

    @Test
    fun aFailedFeedWithoutOnvifHasNoPicture() = runTest {
        val feeds = FakeFeeds(flowOf(CameraFeed.Failed(FeedFailure.Dropped)))
        assertNull(TakeCameraPictureUseCase(feeds, FakeOnvif(snapshot), NoKeyframes)(camera(mjpeg)))
    }

    @Test
    fun givesUpOnAFeedThatNeverConnects() = runTest {
        val feeds = FakeFeeds(
            flow {
                emit(CameraFeed.Connecting)
                awaitCancellation()
            },
        )
        assertNull(TakeCameraPictureUseCase(feeds, FakeOnvif(snapshot), NoKeyframes)(camera(mjpeg)))
    }

    private fun camera(source: StreamSource) = Camera(CameraId("1"), "Front door", source)

    private class FakeFeeds(private val feed: Flow<CameraFeed>, private val video: Flow<CameraFeed> = emptyFlow()) : CameraFeedRepository {
        val watched = mutableListOf<StreamSource>()
        override fun frames(camera: Camera): Flow<CameraFeed> {
            watched += camera.source
            return feed
        }
        override fun retry(camera: Camera) = Unit
        override fun encodedFrames(camera: Camera): Flow<CameraFeed> = video
        override fun stats(camera: Camera): Flow<StreamStats?> = emptyFlow()
        override fun audio(camera: Camera): Flow<AudioChunk> = emptyFlow()
    }

    private class FakeOnvif(private val picture: ByteArray) : OnvifRepository {
        override val isDiscoverySupported = false
        override suspend fun discover(timeout: Duration): List<DiscoveredDevice> = emptyList()
        override suspend fun inspect(deviceServiceUrl: String, credentials: Credentials?): OnvifDevice = error("unused")
        override suspend fun restart(binding: OnvifBinding, credentials: Credentials?) = Unit
        override suspend fun info(binding: OnvifBinding, credentials: Credentials?) = error("unused")
        override suspend fun setClock(binding: OnvifBinding, credentials: Credentials?) = Unit
        override suspend fun goHome(binding: OnvifBinding, credentials: Credentials?) = Unit
        override suspend fun setHome(binding: OnvifBinding, credentials: Credentials?) = Unit
        override suspend fun move(binding: OnvifBinding, credentials: Credentials?, velocity: PtzVelocity) = Unit
        override suspend fun canZoom(binding: OnvifBinding, credentials: Credentials?) = false
        override suspend fun step(binding: OnvifBinding, credentials: Credentials?, amount: PtzVelocity) = Unit
        override suspend fun stop(binding: OnvifBinding, credentials: Credentials?) = Unit
        override suspend fun presets(binding: OnvifBinding, credentials: Credentials?) = emptyList<PtzPreset>()
        override suspend fun goToPreset(binding: OnvifBinding, credentials: Credentials?, preset: PtzPreset) = Unit
        override suspend fun savePreset(binding: OnvifBinding, credentials: Credentials?, name: String) = Unit
        override suspend fun deletePreset(binding: OnvifBinding, credentials: Credentials?, preset: PtzPreset) = Unit
        override fun detections(binding: OnvifBinding, credentials: Credentials?, quietestSound: SoundSensitivity?): Flow<Detection> = emptyFlow()
        override suspend fun detectionKinds(binding: OnvifBinding, credentials: Credentials?): Set<Detection> = emptySet()
        override suspend fun snapshot(binding: OnvifBinding, credentials: Credentials?): ByteArray = picture
    }

    private object NoKeyframes : KeyframeDecoder {
        override val isAvailable = false
        override suspend fun jpeg(keyframe: VideoFrame): ByteArray? = null
    }
}
