package io.github.tiper.vigil.feature.viewer

import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import io.github.tiper.vigil.domain.model.BackgroundRecording
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.CameraSpeaker
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.LightLevel
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.Rotation
import io.github.tiper.vigil.domain.model.SoundSensitivity
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.TalkLoudness
import io.github.tiper.vigil.domain.model.WebPtz
import io.github.tiper.vigil.domain.model.WebPtzBrand
import io.github.tiper.vigil.domain.usecase.CameraControlsUseCase
import io.github.tiper.vigil.domain.usecase.CameraInfoUseCase
import io.github.tiper.vigil.domain.usecase.CameraSpeakerUseCase
import io.github.tiper.vigil.domain.usecase.GetMotionEventPictureUseCase
import io.github.tiper.vigil.domain.usecase.HearsSoundUseCase
import io.github.tiper.vigil.domain.usecase.MarkAimTipSeenUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraAudioUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraFeedUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraWallUseCase
import io.github.tiper.vigil.domain.usecase.ObserveFootageUseCase
import io.github.tiper.vigil.domain.usecase.ObserveMotionEventsUseCase
import io.github.tiper.vigil.domain.usecase.ObserveStreamStatsUseCase
import io.github.tiper.vigil.domain.usecase.ObserveViewSettingsUseCase
import io.github.tiper.vigil.domain.usecase.PtzUseCase
import io.github.tiper.vigil.domain.usecase.RecordCameraUseCase
import io.github.tiper.vigil.domain.usecase.RecordingResults
import io.github.tiper.vigil.domain.usecase.RecordingSupportUseCase
import io.github.tiper.vigil.domain.usecase.RestartCameraUseCase
import io.github.tiper.vigil.domain.usecase.RetryCameraFeedUseCase
import io.github.tiper.vigil.domain.usecase.RotateCameraUseCase
import io.github.tiper.vigil.domain.usecase.SetShowStreamStatsUseCase
import io.github.tiper.vigil.domain.usecase.SetSoundAlertsUseCase
import io.github.tiper.vigil.domain.usecase.TakeSnapshotUseCase
import io.github.tiper.vigil.domain.usecase.TrustCameraCertificateUseCase
import io.github.tiper.vigil.testing.FakeCameras
import io.github.tiper.vigil.testing.FakeControls
import io.github.tiper.vigil.testing.FakeFeeds
import io.github.tiper.vigil.testing.FakeFootage
import io.github.tiper.vigil.testing.FakeMedia
import io.github.tiper.vigil.testing.FakeMotionEvents
import io.github.tiper.vigil.testing.FakeOnvif
import io.github.tiper.vigil.testing.FakeSettings
import io.github.tiper.vigil.testing.FakeSound
import io.github.tiper.vigil.testing.FakeSpeaker
import io.github.tiper.vigil.testing.FakeWebPtz
import io.github.tiper.vigil.testing.camera
import io.github.tiper.vigil.ui.chrome.ChromeState
import io.github.tiper.vigil.ui.feed.Microphone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class CameraViewerViewModelTest {
    private val cameras = FakeCameras(camera("a"), camera("b"), camera("c"))
    private val settings = FakeSettings()
    private val feeds = FakeFeeds()
    private val media = FakeMedia()
    private val onvif = FakeOnvif()
    private val controls = FakeControls()
    private val speaker = FakeSpeaker()
    private val events = FakeMotionEvents()
    private val footage = FakeFootage()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    /** The viewer of [id], watched as the screen would. */
    private fun TestScope.viewer(id: String = "a") = CameraViewerViewModel(
        cameraId = CameraId(id),
        observeCamera = ObserveCameraUseCase(cameras),
        observeCameraFeed = ObserveCameraFeedUseCase(feeds),
        observeCameraAudio = ObserveCameraAudioUseCase(feeds),
        observeCameraWall = ObserveCameraWallUseCase(cameras, settings),
        observeStreamStats = ObserveStreamStatsUseCase(feeds),
        observeViewSettings = ObserveViewSettingsUseCase(settings),
        markAimTipSeen = MarkAimTipSeenUseCase(settings),
        setShowStreamStats = SetShowStreamStatsUseCase(settings),
        retryFeed = RetryCameraFeedUseCase(feeds),
        restartCamera = RestartCameraUseCase(onvif),
        cameraInfo = CameraInfoUseCase(onvif),
        trustCertificate = TrustCameraCertificateUseCase(cameras),
        ptzUseCase = PtzUseCase(onvif, FakeWebPtz()),
        takeSnapshot = TakeSnapshotUseCase(media),
        recordCamera = RecordCameraUseCase(media, feeds, RecordingResults()),
        recordingSupport = RecordingSupportUseCase(FakeFootage(isSupported = false, background = BackgroundRecording.Never)),
        cameraSpeaker = CameraSpeakerUseCase(speaker),
        cameraControls = CameraControlsUseCase(controls),
        rotateCamera = RotateCameraUseCase(cameras),
        hearsSound = HearsSoundUseCase(FakeSound(isAvailable = true)),
        setSoundAlerts = SetSoundAlertsUseCase(settings),
        observeEvents = ObserveMotionEventsUseCase(events),
        getEventPicture = GetMotionEventPictureUseCase(events),
        observeFootage = ObserveFootageUseCase(footage),
        lumaDecoder = { null },
    ).also { viewer ->
        backgroundScope.launch { viewer.state.collect {} }
        backgroundScope.launch { viewer.neighbours.collect {} }
        backgroundScope.launch { viewer.controls.state.collect {} }
        backgroundScope.launch { viewer.talk.speaker.collect {} }
        backgroundScope.launch { viewer.soundAlerts.collect {} }
        backgroundScope.launch { viewer.day.collect {} }
        backgroundScope.launch { viewer.alertsOn.collect {} }
        runCurrent()
    }

    @Test
    fun recordingsThatCannotBeReadLeaveTheDayWithoutThem() = runTest {
        footage.unreadable = true
        assertEquals(emptyList(), viewer().recordedToday.first { it != null })
    }

    @Test
    fun aCameraThatDoesntAnswerAtFirstIsAskedAgainWhetherItZooms() = runTest {
        val turning = camera("a").copy(onvif = OnvifBinding("http://192.0.2.5/onvif/device_service", "main", supportsPtz = true))
        cameras.cameras.value = listOf(turning)
        onvif.zooms = true
        onvif.failing = true
        feeds.feed = flowOf(CameraFeed.Frame(byteArrayOf(1)))
        val viewer = viewer()
        backgroundScope.launch { viewer.ptz.canZoom.collect {} }
        backgroundScope.launch { viewer.feed.collect {} }
        runCurrent()
        assertFalse(viewer.ptz.canZoom.value)

        onvif.failing = false
        advanceTimeBy(6.seconds)
        assertTrue(viewer.ptz.canZoom.value)
    }

    @Test
    fun aCameraIsAskedWhetherItZoomsOnlyOnceItsPictureIsUp() = runTest {
        cameras.cameras.value = listOf(camera("a").copy(onvif = OnvifBinding("http://192.0.2.5/onvif/device_service", "main", supportsPtz = true)))
        onvif.zooms = true
        val viewer = viewer()
        backgroundScope.launch { viewer.ptz.canZoom.collect {} }
        runCurrent()
        assertFalse(viewer.ptz.canZoom.value)

        feeds.feed = flowOf(CameraFeed.Frame(byteArrayOf(1)))
        backgroundScope.launch { viewer.feed.collect {} }
        runCurrent()
        assertTrue(viewer.ptz.canZoom.value)
    }

    @Test
    fun aCameraTurnedThroughItsWebPageZoomsWithoutItsPicture() = runTest {
        cameras.cameras.value = listOf(camera("a").copy(webPtz = WebPtz(WebPtzBrand.entries.first(), "http://192.0.2.5/")))
        val viewer = viewer()
        backgroundScope.launch { viewer.ptz.canZoom.collect {} }
        runCurrent()
        assertTrue(viewer.ptz.canZoom.value)
    }

    private fun TestScope.talking(viewer: CameraViewerViewModel, interruptions: Flow<Unit> = emptyFlow()) = Talking(
        talk = viewer.talk,
        microphone = object : Microphone {
            override val isAllowed = true
            override fun request(onRefused: () -> Unit) = Unit
            override fun openSettings() = Unit
            override fun start() = true
            override val interruptions = interruptions
            override fun stop() = ByteArray(8_000)
        },
        chrome = ChromeState(),
        haptics = object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
        },
        scope = this,
    )

    private fun TestScope.messagesOf(viewer: CameraViewerViewModel) =
        mutableListOf<ViewerMessage>().also {
            backgroundScope.launch { viewer.messages.toList(it) }
            runCurrent()
        }

    @Test
    fun neighboursWrapRound() = runTest {
        assertEquals(CameraViewerViewModel.Neighbours(previous = CameraId("c"), next = CameraId("b")), viewer("a").neighbours.value)
        assertEquals(CameraViewerViewModel.Neighbours(previous = CameraId("b"), next = CameraId("a")), viewer("c").neighbours.value)
    }

    @Test
    fun noNeighboursForTheOnlyCameraOrOneGone() = runTest {
        val gone = viewer("x")
        assertNull(gone.neighbours.value)
        cameras.cameras.value = listOf(camera("a"))
        assertNull(viewer("a").neighbours.value)
    }

    @Test
    fun recordsUntilToggledOffThenCanStartAgain() = runTest {
        val viewer = viewer()
        viewer.toggleRecording()
        assertNotNull(viewer.recording.value)
        assertEquals(1, media.started)

        viewer.toggleRecording()
        runCurrent()
        assertNull(viewer.recording.value)
        assertEquals(1, media.finished)

        viewer.toggleRecording()
        assertNotNull(viewer.recording.value)
        assertEquals(2, media.started)
        viewer.toggleRecording()
        runCurrent()
    }

    @Test
    fun aRecordingThatEndsByItselfLetsANewOneStart() = runTest {
        feeds.ending = true
        val viewer = viewer()
        viewer.toggleRecording()
        runCurrent()
        assertNull(viewer.recording.value)

        viewer.toggleRecording()
        runCurrent()
        assertEquals(2, media.started)
    }

    @Test
    fun aChangeShowsAtOnceAndStays() = runTest {
        val viewer = viewer()
        assertEquals(false, viewer.controls.state.value.light)
        viewer.controls.toggleLight()
        assertEquals(true, viewer.controls.state.value.light)
        assertEquals(true, controls.current.light)
    }

    @Test
    fun aDimmableLightStepsUpThroughItsBrightnessesThenOff() = runTest {
        controls.current = controls.current.copy(lightLevel = LightLevel.Full)
        val viewer = viewer()
        // Off, so the first press lights it faintly rather than at whatever it last was.
        viewer.controls.toggleLight()
        runCurrent()
        assertEquals(true, viewer.controls.state.value.light)
        assertEquals(LightLevel.Faint, controls.current.lightLevel)

        for (expected in listOf(LightLevel.Low, LightLevel.Half, LightLevel.Full)) {
            viewer.controls.toggleLight()
            runCurrent()
            assertEquals(expected, controls.current.lightLevel)
            assertEquals(true, viewer.controls.state.value.light)
        }
        // Past the brightest it goes off again.
        viewer.controls.toggleLight()
        runCurrent()
        assertEquals(false, viewer.controls.state.value.light)
        assertEquals(false, controls.current.light)
    }

    @Test
    fun aLightThatOnlySwitchesIsStillJustToggled() = runTest {
        val viewer = viewer()
        assertNull(viewer.controls.state.value.lightLevel)
        viewer.controls.toggleLight()
        runCurrent()
        assertEquals(true, controls.current.light)
        viewer.controls.toggleLight()
        runCurrent()
        assertEquals(false, controls.current.light)
    }

    @Test
    fun aRefusedChangeGoesBack() = runTest {
        val viewer = viewer()
        val messages = messagesOf(viewer)
        controls.failing = true
        viewer.controls.toggleLight()
        runCurrent()
        assertEquals(false, viewer.controls.state.value.light)
        assertEquals(listOf<ViewerMessage>(ViewerMessage.ControlFailed), messages)
    }

    @Test
    fun anotherLensAsksTheCameraAgain() = runTest {
        val viewer = viewer()
        viewer.controls.switchLens()
        assertEquals(2, controls.asked)
        assertEquals(DeviceCameraLens.Front, viewer.controls.state.value.lens)
        assertNull(viewer.controls.state.value.light)
    }

    @Test
    fun aTapIsNoClipToSend() = runTest {
        val viewer = viewer()
        val messages = messagesOf(viewer)
        viewer.talk.send(ByteArray(100))
        runCurrent()
        assertEquals(listOf<ViewerMessage>(ViewerMessage.HoldToTalk), messages)
        assertEquals(emptyList(), speaker.played)
    }

    /** The phone turning as Talk is held: its button goes, another comes, and what was said goes out. */
    @Test
    fun aHeldTalkButtonThatGoesSendsWhatWasSaid() = runTest {
        val talking = talking(viewer())
        talking.buttonShown()
        talking.start(held = true)
        talking.buttonShown()
        talking.buttonGone()
        runCurrent()
        assertEquals(1, speaker.played.size)
    }

    /** The picture going small as Talk is held: the button goes with nothing to send to, whichever stop comes first. */
    @Test
    fun goingSmallAsTalkIsHeldSendsNothing() = runTest {
        val talking = talking(viewer())
        talking.buttonShown()
        talking.start(held = true)
        talking.small = true
        talking.buttonGone()
        runCurrent()
        assertFalse(talking.recording)
        assertEquals(emptyList(), speaker.played)
    }

    /** The finger lifting as the panel fades out, after the picture went small: the release comes first. */
    @Test
    fun lettingGoOfTalkAfterGoingSmallSendsNothing() = runTest {
        val talking = talking(viewer())
        talking.buttonShown()
        talking.start(held = true)
        talking.small = true
        talking.stop(send = true)
        talking.buttonGone()
        runCurrent()
        assertEquals(emptyList(), speaker.played)
    }

    /** Started with a key, then the picture tapped to have the screen to itself: no button is left to stop it with. */
    @Test
    fun theLastTalkButtonGoingStopsWhatAKeyStarted() = runTest {
        val talking = talking(viewer())
        talking.buttonShown()
        talking.start()
        talking.buttonGone()
        runCurrent()
        assertFalse(talking.recording)
        assertEquals(emptyList(), speaker.played)
    }

    /** Turning the phone brings another button before the last one goes, and that one can stop it. */
    @Test
    fun aKeyStartedTalkGoesOnWithAnotherButton() = runTest {
        val talking = talking(viewer())
        talking.buttonShown()
        talking.start()
        talking.buttonShown()
        talking.buttonGone()
        runCurrent()
        assertTrue(talking.recording)
    }

    /** A call coming in as Talk is held: the finger lifting later isn't sending what was said before it. */
    @Test
    fun anInterruptedTalkStopsAndSendsNothing() = runTest {
        val viewer = viewer()
        val messages = messagesOf(viewer)
        val interruptions = MutableSharedFlow<Unit>()
        val talking = talking(viewer, interruptions)
        backgroundScope.launch { talking.stopWhenInterrupted() }
        runCurrent()
        interruptions.emit(Unit)
        runCurrent()
        assertEquals(emptyList(), messages)

        talking.start(held = true)
        interruptions.emit(Unit)
        runCurrent()
        assertFalse(talking.recording)
        assertFalse(viewer.talk.speaking.value)

        talking.stop(send = true)
        runCurrent()
        assertEquals(emptyList(), speaker.played)
        assertEquals(listOf<ViewerMessage>(ViewerMessage.MicrophoneFailed), messages)
    }

    /** Holds Talk, says [clip] and lets go. */
    private fun ViewerTalk.say(clip: ByteArray) {
        setSpeaking(true)
        setSpeaking(false)
        send(clip)
    }

    @Test
    fun aClipTheSpeakerRefusesIsTold() = runTest {
        val viewer = viewer()
        val messages = messagesOf(viewer)
        speaker.failing = true
        viewer.talk.say(ByteArray(8_000))
        runCurrent()
        assertEquals(listOf<ViewerMessage>(ViewerMessage.SpeakerFailed), messages)
        assertFalse(viewer.talk.sending.value)
    }

    /** Its address and password edited, here or on a synced device, before the speaker there has been found. */
    @Test
    fun aCameraMovedToAnotherAddressIsntSentItsPasswordAtTheOldOne() = runTest {
        val viewer = viewer()
        val messages = messagesOf(viewer)
        assertNotNull(viewer.talk.speaker.value)

        speaker.answering.value = false
        val moved = camera("a").copy(source = StreamSource.Mjpeg("http://192.0.2.9"), credentials = Credentials("viewer", "new"))
        cameras.cameras.value = listOf(moved)
        runCurrent()
        assertNull(viewer.talk.speaker.value)
        viewer.talk.say(ByteArray(8_000))
        runCurrent()
        assertEquals(emptyList(), speaker.playedOn)
        assertEquals(listOf<ViewerMessage>(ViewerMessage.SpeakerFailed), messages)

        speaker.answering.value = true
        runCurrent()
        viewer.talk.say(ByteArray(8_000))
        runCurrent()
        assertEquals(listOf<Pair<Camera, CameraSpeaker>>(moved to CameraSpeaker.Backchannel("http://192.0.2.9")), speaker.playedOn)
    }

    /** The clip going out in the moment between the camera changing and its old speaker being let go. */
    @Test
    fun aSpeakerIsOnlyUsedWithTheCameraItWasFoundFor() = runTest {
        var shown = camera("a")
        val messages = Channel<ViewerMessage>(Channel.BUFFERED)
        val talk = ViewerTalk(backgroundScope, CameraSpeakerUseCase(speaker), flowOf(shown), messages) { shown }
        backgroundScope.launch { talk.speaker.collect {} }
        runCurrent()
        assertNotNull(talk.speaker.value)

        shown = shown.copy(source = StreamSource.Mjpeg("http://192.0.2.9"))
        talk.say(ByteArray(8_000))
        runCurrent()
        assertEquals(emptyList(), speaker.playedOn)
        assertEquals(ViewerMessage.SpeakerFailed, messages.tryReceive().getOrNull())
    }

    /** Its new speaker can be known already, from the last time it was there. */
    @Test
    fun aClipIsntSentToACameraThatMovedWhileItWasRecorded() = runTest {
        val viewer = viewer()
        val messages = messagesOf(viewer)
        viewer.talk.setSpeaking(true)
        cameras.cameras.value = listOf(camera("a").copy(source = StreamSource.Mjpeg("http://192.0.2.9")))
        runCurrent()
        assertNotNull(viewer.talk.speaker.value)
        viewer.talk.setSpeaking(false)
        viewer.talk.send(ByteArray(8_000))
        runCurrent()
        assertEquals(emptyList(), speaker.playedOn)
        assertEquals(listOf<ViewerMessage>(ViewerMessage.SpeakerFailed), messages)

        viewer.talk.say(ByteArray(8_000))
        runCurrent()
        assertEquals(1, speaker.playedOn.size)
    }

    @Test
    fun anEditThatLeavesTheCameraWhereItIsKeepsItsSpeaker() = runTest {
        val viewer = viewer()
        val louder = camera("a").copy(name = "Porch", talkLoudness = TalkLoudness.entries.last { it != TalkLoudness.Normal })
        cameras.cameras.value = listOf(louder)
        runCurrent()
        assertEquals(1, speaker.asked)
        viewer.talk.say(ByteArray(8_000))
        runCurrent()
        assertEquals(louder, speaker.playedOn.single().first)
    }

    @Test
    fun subscribingToACamerasSoundsKeepsThemToThisDevice() = runTest {
        cameras.cameras.value = listOf(camera("a").copy(source = StreamSource.Rtsp("rtsp://a")))
        val viewer = viewer()
        runCurrent()
        assertEquals(false, viewer.soundAlerts.value)

        viewer.setSoundAlerts(true)
        runCurrent()

        assertEquals(true, viewer.soundAlerts.value)
        assertEquals(SoundSensitivity.Medium, settings.state.value.ownAlerts[CameraId("a")]?.sound)
        assertNull(cameras.cameras.value.first { it.id == CameraId("a") }.motion.sound, "no other device is subscribed")
        assertTrue(settings.state.value.watchInBackground, "and they arrive with Vigil closed")
    }

    @Test
    fun aCameraWithoutSoundHasNoSoundAlertsToOffer() = runTest {
        val viewer = viewer()
        runCurrent()
        assertNull(viewer.soundAlerts.value)
    }

    @Test
    fun aChangeToTheCameraThatIsntSavedIsSaid() = runTest {
        val viewer = viewer()
        val messages = messagesOf(viewer)
        cameras.failing = true
        settings.failing = true
        viewer.rotate()
        viewer.trust("ab".repeat(32))
        viewer.setSoundAlerts(true)
        runCurrent()
        assertEquals(List<ViewerMessage>(3) { ViewerMessage.NotSaved }, messages)

        cameras.failing = false
        viewer.rotate()
        runCurrent()
        assertEquals(3, messages.size)
        assertEquals(Rotation.Quarter, cameras.cameras.value.first { it.id == CameraId("a") }.orientation.rotation)
    }

    @OptIn(ExperimentalTime::class)
    private fun event(id: String, camera: String, at: Instant) = MotionEvent(id, CameraId(camera), camera, at, jpeg = null)

    @OptIn(ExperimentalTime::class)
    @Test
    fun theDayHasThisCamerasEventsAlone() = runTest {
        val now = Clock.System.now()
        events.events.value = listOf(event("2", "b", now), event("1", "a", now))
        val viewer = viewer()
        assertEquals(listOf("1"), viewer.day.value?.happenings?.map { it.latest.id })

        events.add(event("3", "a", now))
        runCurrent()
        assertEquals(setOf("1", "3"), viewer.day.value?.happenings?.flatMap { it.events }?.map { it.id }?.toSet())
    }

    @Test
    fun saysWhetherAnythingIsWatchedFor() = runTest {
        cameras.cameras.value = listOf(camera("a").copy(source = StreamSource.Rtsp("rtsp://a")))
        val viewer = viewer()
        assertEquals(false, viewer.alertsOn.value)
        viewer.setSoundAlerts(true)
        runCurrent()
        assertEquals(true, viewer.alertsOn.value)
    }
}
