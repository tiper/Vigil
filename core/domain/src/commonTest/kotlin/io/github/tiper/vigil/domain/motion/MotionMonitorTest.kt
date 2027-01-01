package io.github.tiper.vigil.domain.motion

import io.github.tiper.vigil.domain.FakeCameraRepository
import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.domain.model.LumaFrame
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.model.MotionSettings
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.OnvifDevice
import io.github.tiper.vigil.domain.model.OnvifUnsupportedException
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.QuietHours
import io.github.tiper.vigil.domain.model.SoundSensitivity
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.domain.model.ViewSettings
import io.github.tiper.vigil.domain.repository.CameraFeedRepository
import io.github.tiper.vigil.domain.repository.MediaRepository
import io.github.tiper.vigil.domain.repository.MotionEventRepository
import io.github.tiper.vigil.domain.repository.OnvifRepository
import io.github.tiper.vigil.domain.repository.SettingsRepository
import io.github.tiper.vigil.domain.repository.UnsavedRecordingRepository
import io.github.tiper.vigil.domain.service.KeyframeDecoder
import io.github.tiper.vigil.domain.service.PcmOnly
import io.github.tiper.vigil.domain.service.SoundDecoder
import io.github.tiper.vigil.video.AudioFormat
import io.github.tiper.vigil.video.VideoFrame
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(kotlin.time.ExperimentalTime::class)
class MotionMonitorTest {
    private val picture = byteArrayOf(1, 2, 3)
    private val binding = OnvifBinding("http://10.0.0.5/onvif/device_service", "main", supportsPtz = false)
    private val rtspCamera = Camera(
        id = CameraId("front"),
        name = "Front",
        source = StreamSource.Rtsp("rtsp://10.0.0.5/main"),
        onvif = binding,
        motion = MotionSettings(enabled = true),
    )

    @Test
    fun rtspCamerasAlertOnTheirOwnDetections() = runTest {
        val onvif = FakeOnvif { flowOf(Detection.Motion, Detection.Motion) }
        val events = monitor(rtspCamera, onvif)

        runCurrent()

        // Two detections inside the cooldown make one alert, with the camera's picture.
        assertEquals(listOf("front"), events.value.map { it.cameraId.value })
        assertContentEquals(picture, events.value.single().jpeg)
    }

    @Test
    fun quietHoursLogMotionWithoutAlerting() = runTest {
        val cameras = FakeCameraRepository().apply { this.cameras.value = listOf(rtspCamera) }
        val events = FakeEvents()
        val all = FakeSettings(QuietHours(0, 0))
        val monitor = MotionMonitor(cameras, FakeFeeds(), { null }, FakeKeyframes(), events, FakeOnvif { flowOf(Detection.Motion) }, all, { 0 }, NoClips, MotionActivity(), Hears)
        val alerts = mutableListOf<MotionEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { monitor.alerts.toList(alerts) }
        monitor.start(backgroundScope)

        runCurrent()

        assertEquals(1, events.events.value.size)
        assertEquals(0, alerts.size)
    }

    @Test
    fun motionThatTurnsOutToBeSomeoneStillAlerts() = runTest {
        val events = monitor(rtspCamera, FakeOnvif { flowOf(Detection.Motion, Detection.Person, Detection.Person, Detection.Vehicle) })

        runCurrent()

        assertEquals(setOf(Detection.Motion, Detection.Person), events.value.mapTo(mutableSetOf()) { it.detection })
        assertEquals(2, events.value.size)
    }

    @Test
    fun alertsOnlyForTheKindsChosen() = runTest {
        val camera = rtspCamera.copy(motion = MotionSettings(enabled = true, alertFor = setOf(Detection.Person, Detection.Vehicle)))
        val events = monitor(camera, FakeOnvif { flowOf(Detection.Motion, Detection.Animal, Detection.Vehicle) })

        runCurrent()

        assertEquals(listOf(Detection.Vehicle), events.value.map { it.detection })
    }

    @Test
    fun whatIsLeftOutDoesNotHoldBackWhatIsChosen() = runTest {
        val camera = rtspCamera.copy(motion = MotionSettings(enabled = true, alertFor = setOf(Detection.Vehicle)))
        // A person is likelier to matter than a vehicle, and would otherwise start the cooldown.
        val events = monitor(camera, FakeOnvif { flowOf(Detection.Person, Detection.Vehicle) })

        runCurrent()

        assertEquals(listOf(Detection.Vehicle), events.value.map { it.detection })
    }

    @Test
    fun resubscribesAfterTheCameraDropsOut() = runTest {
        var subscriptions = 0
        val onvif = FakeOnvif {
            flow {
                if (subscriptions++ == 0) throw Exception("Connection reset")
                emit(Detection.Motion)
            }
        }
        val events = monitor(rtspCamera, onvif)

        runCurrent()
        assertEquals(0, events.value.size)
        advanceTimeBy(MotionMonitor.MIN_BACKOFF + 1.seconds)
        assertEquals(1, events.value.size)
    }

    @Test
    fun watchesPixelsWhereTheCameraHasNoEvents() = runTest {
        val feeds = FakeFeeds()
        monitor(rtspCamera.copy(source = StreamSource.Mjpeg("http://10.0.0.5/video")), FakeOnvif { throw OnvifUnsupportedException() }, feeds)

        runCurrent()

        assertEquals(listOf("front"), feeds.watched)
    }

    @Test
    fun rtspCamerasWithoutOnvifAreWatchedByKeyframe() = runTest {
        val feeds = FakeFeeds()
        monitor(rtspCamera.copy(onvif = null), FakeOnvif { error("not subscribed") }, feeds)

        runCurrent()

        assertEquals(listOf("front"), feeds.encoded)
    }

    @Test
    fun rtspCamerasAreLeftAloneWhereKeyframesCantBeDecoded() = runTest {
        val feeds = FakeFeeds()
        monitor(rtspCamera.copy(onvif = null), FakeOnvif { error("not subscribed") }, feeds, FakeKeyframes(isAvailable = false))

        runCurrent()

        assertEquals(emptyList(), feeds.encoded)
    }

    @Test
    fun comparesKeyframesOfTheLighterStream() = runTest {
        val feeds = FakeFeeds()
        feeds.video = flow {
            repeat(4) {
                // Only keyframes count: the frames between them would need the whole stream decoded.
                emit(CameraFeed.Video(VideoFrame(emptyList(), 0, isKeyframe = false)))
                emit(CameraFeed.Video(VideoFrame(listOf(byteArrayOf(if (it < 2) 0 else 100)), 0, isKeyframe = true)))
                delay(MotionMonitor.KEYFRAME_INTERVAL)
            }
        }
        val light = StreamSource.Rtsp("rtsp://10.0.0.5/sub")
        val events = monitor(rtspCamera.copy(onvif = null, preview = light), FakeOnvif { error("not subscribed") }, feeds)

        advanceTimeBy(MotionMonitor.KEYFRAME_INTERVAL * 5)

        assertEquals(listOf<StreamSource>(light), feeds.encodedSources)
        assertEquals(1, events.value.size)
    }

    @Test
    fun aKeyframeThatShowsMotionIsDecodedOnce() = runTest {
        val feeds = FakeFeeds()
        feeds.video = flow {
            repeat(4) {
                emit(CameraFeed.Video(VideoFrame(listOf(byteArrayOf(if (it < 2) 0 else 100)), 0, isKeyframe = true)))
                delay(MotionMonitor.KEYFRAME_INTERVAL)
            }
        }
        // Where the platform can't read brightness on its own, the JPEG it makes for that is the one the event keeps.
        val keyframes = FakeKeyframes()
        val events = monitor(rtspCamera.copy(onvif = null), FakeOnvif { error("not subscribed") }, feeds, keyframes)

        advanceTimeBy(MotionMonitor.KEYFRAME_INTERVAL * 5)

        assertEquals(1, events.value.size)
        assertEquals(keyframes.decoded.distinct(), keyframes.decoded)
    }

    @Test
    fun aKeyframeIsKeptOnlyWhenItShowsMotionStarting() = runTest {
        val feeds = FakeFeeds()
        feeds.video = flow {
            repeat(4) {
                emit(CameraFeed.Video(VideoFrame(listOf(byteArrayOf(if (it < 2) 0 else 100)), 0, isKeyframe = true)))
                delay(MotionMonitor.KEYFRAME_INTERVAL)
            }
        }
        // Like a hardware decoder, whose picture is gone once it's read: whether to keep it is asked then.
        val asked = mutableListOf<Boolean>()
        val keyframes = object : KeyframeDecoder {
            override val isAvailable = true
            override suspend fun jpeg(keyframe: VideoFrame): ByteArray? = error("decoded again")
            override suspend fun luma(keyframe: VideoFrame): LumaFrame? = error("decoded again")
            override suspend fun decode(keyframe: VideoFrame, wantsPicture: (LumaFrame) -> Boolean): KeyframeDecoder.Decoded {
                val luma = LumaFrame(2, 1, intArrayOf(0, keyframe.nals[0][0].toInt()))
                val wanted = wantsPicture(luma).also { asked += it }
                return KeyframeDecoder.Decoded(luma, if (wanted) keyframe.nals[0] else null)
            }
        }
        val events = monitor(rtspCamera.copy(onvif = null), FakeOnvif { error("not subscribed") }, feeds, keyframes)

        advanceTimeBy(MotionMonitor.KEYFRAME_INTERVAL * 5)

        // Only the keyframe where motion started was kept, from the one decode.
        assertEquals(listOf(false, true, false), asked)
        assertEquals(1, events.value.size)
        assertContentEquals(byteArrayOf(100), events.value.single().jpeg)
    }

    @Test
    fun changingOneCameraLeavesTheOthersWatched() = runTest {
        val feeds = FakeFeeds()
        val other = rtspCamera.copy(id = CameraId("back"), name = "Back", source = StreamSource.Mjpeg("http://10.0.0.6/video"), onvif = null)
        val front = other.copy(id = CameraId("front"), name = "Front", source = StreamSource.Mjpeg("http://10.0.0.5/video"))
        val cameras = FakeCameraRepository().apply { this.cameras.value = listOf(front, other) }
        MotionMonitor(cameras, feeds, { null }, FakeKeyframes(), FakeEvents(), FakeOnvif { error("not subscribed") }, FakeSettings(), { 0 }, NoClips, MotionActivity(), Hears).start(backgroundScope)
        runCurrent()
        assertEquals(listOf("front", "back"), feeds.watched)

        cameras.cameras.value = listOf(front.copy(name = "Front door"), other)
        runCurrent()

        assertEquals(listOf("front", "back", "front"), feeds.watched)
    }

    @Test
    fun watchesOnlyWhileAllowed() = runTest {
        val feeds = FakeFeeds()
        val cameras = FakeCameraRepository().apply { this.cameras.value = listOf(rtspCamera.copy(onvif = null, source = StreamSource.Mjpeg("http://10.0.0.5/video"))) }
        val allowed = MutableStateFlow(false)
        val monitor = MotionMonitor(cameras, feeds, { null }, FakeKeyframes(), FakeEvents(), FakeOnvif { error("not subscribed") }, FakeSettings(), { 0 }, NoClips, MotionActivity(), Hears)
        monitor.start(backgroundScope, allowed)
        runCurrent()
        assertEquals(0, feeds.watched.size)

        allowed.value = true
        runCurrent()
        assertEquals(1, feeds.watched.size)
        assertEquals(1, monitor.watching.value)

        allowed.value = false
        runCurrent()
        assertEquals(0, monitor.watching.value)
    }

    /** A second of 16-bit 8 kHz mono at [amplitude], in tenths as a camera sends it. */
    private fun second(amplitude: Int): List<AudioChunk> = List(10) {
        AudioChunk(AudioFormat.Pcm16(8000, 1), ByteArray(1600) { i -> if (i % 2 == 0) amplitude.toByte() else (amplitude shr 8).toByte() })
    }

    @Test
    fun aCameraThatSaysWhatItHearsIsToldAboutWithNoStreamOpen() = runTest {
        // A phone being a camera listens for itself: holding its stream open here all night would only double that.
        val feeds = FakeFeeds()
        val camera = rtspCamera.copy(motion = MotionSettings(enabled = false, sound = SoundSensitivity.Medium))

        val events = monitor(camera, FakeOnvif(kinds = setOf(Detection.Sound)) { flowOf(Detection.Sound) }, feeds)
        advanceTimeBy(1.seconds)
        runCurrent()

        assertEquals(Detection.Sound, events.value.single().detection)
        assertTrue(feeds.encoded.isEmpty(), "nothing streamed: ${feeds.encoded}")
    }

    @Test
    fun aCameraThatWasOffWhenAskedIsToldAboutOnceItIsBack() = runTest {
        // It couldn't say what it hears while off: listened to until it can.
        val feeds = FakeFeeds().apply { sound = flow { awaitCancellation() } }
        val onvif = FakeOnvif { flowOf(Detection.Sound) }
        val camera = rtspCamera.copy(motion = MotionSettings(enabled = false, sound = SoundSensitivity.Medium))

        val events = monitor(camera, onvif, feeds)
        runCurrent()
        assertTrue(events.value.isEmpty())
        onvif.kinds = setOf(Detection.Sound)
        advanceTimeBy(MotionMonitor.SOUND_ASKED_AGAIN + 1.seconds)
        runCurrent()

        assertEquals(Detection.Sound, events.value.single().detection, "told by the camera itself now")
    }

    @Test
    fun soundsTheCameraDoesNotReportAreListenedFor() = runTest {
        val feeds = FakeFeeds()
        val camera = rtspCamera.copy(motion = MotionSettings(enabled = false, sound = SoundSensitivity.Medium))

        monitor(camera, FakeOnvif(kinds = setOf(Detection.Person)) { flow { awaitCancellation() } }, feeds)
        advanceTimeBy(1.seconds)
        runCurrent()

        assertEquals(listOf("front"), feeds.encoded, "its stream is open, for its sound")
    }

    @Test
    fun aCameraCanBeListenedToWithoutBeingWatched() = runTest {
        val keyframe = VideoFrame(listOf(picture), timestamp = 0, isKeyframe = true)
        val feeds = FakeFeeds().apply {
            video = flow { emit(CameraFeed.Video(keyframe)); awaitCancellation() }
            sound = flow {
                delay(1)
                repeat(3) { second(30).forEach { emit(it) } }
                repeat(2) { second(3000).forEach { emit(it) } }
            }
        }
        val camera = rtspCamera.copy(onvif = null, motion = MotionSettings(enabled = false, sound = SoundSensitivity.Medium))

        val events = monitor(camera, FakeOnvif { error("not subscribed") }, feeds)
        advanceTimeBy(1.seconds)
        runCurrent()

        val heard = events.value.single()
        assertEquals(Detection.Sound, heard.detection)
        assertContentEquals(picture, heard.jpeg, "the latest keyframe, decoded")
    }

    @Test
    fun eachDeviceCanHaveItsOwnAlerts() = runTest {
        val shared = rtspCamera.copy(onvif = null, motion = MotionSettings(sound = SoundSensitivity.High))
        val quiet = rtspCamera.copy(id = CameraId("nursery"), onvif = null, motion = MotionSettings())
        val cameras = FakeCameraRepository().apply { this.cameras.value = listOf(shared, quiet) }
        // This device listens to the nursery, which the others don't, and not to the one they all do.
        val here = FakeSettings(ownAlerts = mapOf(quiet.id to MotionSettings(sound = SoundSensitivity.Medium), shared.id to MotionSettings()))
        val feeds = FakeFeeds()
        val monitor = MotionMonitor(cameras, feeds, { null }, FakeKeyframes(), FakeEvents(), FakeOnvif { error("not subscribed") }, here, { 0 }, NoClips, MotionActivity(), Hears)
        monitor.start(backgroundScope)
        runCurrent()

        assertEquals(listOf("nursery"), feeds.encoded)
    }

    @Test
    fun soundAlertsNeedAStreamWithSound() = runTest {
        val cameras = FakeCameraRepository().apply {
            this.cameras.value = listOf(rtspCamera.copy(onvif = null, source = StreamSource.Mjpeg("http://10.0.0.5/video"), motion = MotionSettings(sound = SoundSensitivity.High)))
        }
        val monitor = MotionMonitor(cameras, FakeFeeds(), { null }, FakeKeyframes(), FakeEvents(), FakeOnvif { error("not subscribed") }, FakeSettings(), { 0 }, NoClips, MotionActivity(), Hears)
        monitor.start(backgroundScope)
        runCurrent()

        assertEquals(0, monitor.watching.value)
    }

    private fun TestScope.monitor(
        camera: Camera,
        onvif: OnvifRepository,
        feeds: FakeFeeds = FakeFeeds(),
        keyframes: KeyframeDecoder = FakeKeyframes(),
    ): MutableStateFlow<List<MotionEvent>> {
        val cameras = FakeCameraRepository().apply { this.cameras.value = listOf(camera) }
        val events = FakeEvents()
        MotionMonitor(cameras, feeds, { LumaFrame(2, 1, intArrayOf(0, it[0].toInt())) }, keyframes, events, onvif, FakeSettings(), { 0 }, NoClips, MotionActivity(), Hears).start(backgroundScope)
        return events.events
    }

    private inner class FakeOnvif(var kinds: Set<Detection> = emptySet(), private val detections: () -> Flow<Detection>) : OnvifRepository {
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
        override fun detections(binding: OnvifBinding, credentials: Credentials?, quietestSound: SoundSensitivity?): Flow<Detection> = detections()
        override suspend fun detectionKinds(binding: OnvifBinding, credentials: Credentials?): Set<Detection> = kinds
        override suspend fun snapshot(binding: OnvifBinding, credentials: Credentials?): ByteArray = picture
    }

    private class FakeFeeds : CameraFeedRepository {
        override fun retry(camera: Camera) = Unit
        override fun encodedFrames(camera: Camera): Flow<CameraFeed> = video.onStart {
            encoded += camera.id.value
            encodedSources += camera.source
        }

        var video: Flow<CameraFeed> = flow { awaitCancellation() }
        val encodedSources = mutableListOf<StreamSource>()
        val encoded = mutableListOf<String>()
        val watched = mutableListOf<String>()
        override fun frames(camera: Camera): Flow<CameraFeed> = flow { watched += camera.id.value }
        override fun stats(camera: Camera): Flow<StreamStats?> = emptyFlow()
        var sound: Flow<AudioChunk> = emptyFlow()
        override fun audio(camera: Camera): Flow<AudioChunk> = sound
    }

    /** Hears PCM only, as the cameras here send. */
    private object Hears : SoundDecoder {
        override val isAvailable = true
        override fun open(): SoundDecoder.Decoding = PcmOnly
    }

    private class FakeSettings(quietHours: QuietHours? = null, ownAlerts: Map<CameraId, MotionSettings> = emptyMap()) : SettingsRepository {
        private val settings = MutableStateFlow(ViewSettings(quietHours = quietHours, ownAlerts = ownAlerts))
        override fun observeViewSettings(): Flow<ViewSettings> = settings
        override suspend fun updateViewSettings(transform: (ViewSettings) -> ViewSettings) = settings.update(transform)
    }

    private class FakeKeyframes(override val isAvailable: Boolean = true) : KeyframeDecoder {
        /** Each keyframe decoded, once for each time. */
        val decoded = mutableListOf<VideoFrame>()

        override suspend fun jpeg(keyframe: VideoFrame): ByteArray? = keyframe.nals.firstOrNull().also { decoded += keyframe }
    }

    private class FakeEvents : MotionEventRepository {
        val events = MutableStateFlow<List<MotionEvent>>(emptyList())
        override fun observeEvents(): Flow<List<MotionEvent>> = events
        override suspend fun add(event: MotionEvent) = events.update { listOf(event) + it }
        override suspend fun attachClip(id: String, fileName: String) = true
        override fun observeUnseenCount(): Flow<Int> = emptyFlow()
        override suspend fun picture(id: String): ByteArray? = null
        override suspend fun remove(id: String): MotionEvent? = null
        override suspend fun remove(ids: Set<String>): List<MotionEvent> = emptyList()
        override suspend fun restore(events: List<MotionEvent>) = Unit
        override suspend fun markSeen() = Unit
    }

    private val NoClips get() = MotionClips(FakeFeeds(), NoMedia, FakeEvents(), NoUnsaved)

    private object NoUnsaved : UnsavedRecordingRepository {
        override fun observeSize(): Flow<Long> = emptyFlow()
        override suspend fun freeSpace() = 0L
        override suspend fun retry() = UnsavedRecordingRepository.Retried()
        override suspend fun deleteAll() = Unit
    }

    private object NoMedia : MediaRepository {
        override val isRecordingSupported = false
        override suspend fun saveSnapshot(cameraName: String, jpeg: ByteArray, orientation: PictureOrientation) = error("unused")
        override suspend fun startRecording(cameraName: String, orientation: PictureOrientation, at: kotlin.time.Instant?) = error("unused")
        override suspend fun playVideo(fileName: String) = false
        override suspend fun deleteVideo(fileName: String) = Unit
    }
}
