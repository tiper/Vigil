package io.github.tiper.vigil.feature.cameras.editor

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraBrand
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.CameraModel
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.MotionSettings
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.RecordingMode
import io.github.tiper.vigil.domain.model.RtspProbeResult
import io.github.tiper.vigil.domain.model.SoundSensitivity
import io.github.tiper.vigil.domain.model.StreamDetection
import io.github.tiper.vigil.domain.model.StreamPaths
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.StreamTrial
import io.github.tiper.vigil.domain.model.ViewSettings
import io.github.tiper.vigil.domain.model.WebPtz
import io.github.tiper.vigil.domain.model.WebPtzBrand
import io.github.tiper.vigil.domain.model.hostAndPort
import io.github.tiper.vigil.domain.repository.CameraRepository
import io.github.tiper.vigil.domain.repository.RtspProbeRepository
import io.github.tiper.vigil.domain.repository.SettingsRepository
import io.github.tiper.vigil.domain.usecase.AddCameraChannelsUseCase
import io.github.tiper.vigil.domain.usecase.DeleteCameraUseCase
import io.github.tiper.vigil.domain.usecase.DetectCameraStreamsUseCase
import io.github.tiper.vigil.domain.usecase.FindStreamProblemUseCase
import io.github.tiper.vigil.domain.usecase.FindWebPtzUseCase
import io.github.tiper.vigil.domain.usecase.GetDetectionKindsUseCase
import io.github.tiper.vigil.domain.usecase.HearsSoundUseCase
import io.github.tiper.vigil.domain.usecase.LearnStreamPathsUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCamerasUseCase
import io.github.tiper.vigil.domain.usecase.ObserveOwnAlertsUseCase
import io.github.tiper.vigil.domain.usecase.ObserveRecordingModeUseCase
import io.github.tiper.vigil.domain.usecase.ObserveViewSettingsUseCase
import io.github.tiper.vigil.domain.usecase.RecordCameraUseCase
import io.github.tiper.vigil.domain.usecase.RecordingResults
import io.github.tiper.vigil.domain.usecase.RecordingSupportUseCase
import io.github.tiper.vigil.domain.usecase.SaveCameraUseCase
import io.github.tiper.vigil.domain.usecase.SaveCameraUseCase.ValidationError
import io.github.tiper.vigil.domain.usecase.SetOwnAlertsUseCase
import io.github.tiper.vigil.domain.usecase.SetRecordingModeUseCase
import io.github.tiper.vigil.domain.usecase.SetWatchInBackgroundUseCase
import io.github.tiper.vigil.domain.usecase.SpotsMotionInVideoUseCase
import io.github.tiper.vigil.domain.usecase.TakeCameraPictureUseCase
import io.github.tiper.vigil.feature.cameras.ChangeFailure
import io.github.tiper.vigil.testing.FakeCameras
import io.github.tiper.vigil.testing.FakeFeeds
import io.github.tiper.vigil.testing.FakeFootage
import io.github.tiper.vigil.testing.FakeKeyframes
import io.github.tiper.vigil.testing.FakeMedia
import io.github.tiper.vigil.testing.FakeOnvif
import io.github.tiper.vigil.testing.FakeRtspProbe
import io.github.tiper.vigil.testing.FakeSettings
import io.github.tiper.vigil.testing.FakeSound
import io.github.tiper.vigil.testing.FakeWebPtz
import io.github.tiper.vigil.testing.InMemoryLearnedPaths
import io.github.tiper.vigil.testing.camera
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class CameraEditorViewModelTest {
    private val cameras = FakeCameras()
    private val settings = FakeSettings()
    private val onvif = FakeOnvif()
    private val web = FakeWebPtz()
    private val feeds = FakeFeeds()
    private var rtsp: RtspProbeRepository = FakeRtspProbe()
    private var decodesVideo = false
    private val learned = InMemoryLearnedPaths()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun editor(cameraId: CameraId? = null, found: DiscoveredDevice? = null, stored: CameraRepository = cameras, recordings: SettingsRepository = settings) = CameraEditorViewModel(
        cameraId = cameraId,
        found = found,
        observeCamera = ObserveCameraUseCase(cameras),
        saveCamera = SaveCameraUseCase(stored),
        deleteCamera = DeleteCameraUseCase(cameras),
        detectStreams = DetectCameraStreamsUseCase(onvif, rtsp, learned),
        addChannels = AddCameraChannelsUseCase(SaveCameraUseCase(stored), FakeRtspProbe()),
        findWebPtz = FindWebPtzUseCase(web),
        getDetectionKinds = GetDetectionKindsUseCase(onvif),
        spotsMotionInVideo = SpotsMotionInVideoUseCase(FakeKeyframes(decodesVideo)),
        hearsSound = HearsSoundUseCase(FakeSound(isAvailable = true)),
        recordCamera = RecordCameraUseCase(FakeMedia(), FakeFeeds(ending = true), RecordingResults()),
        recordingSupport = RecordingSupportUseCase(FakeFootage()),
        observeRecordingMode = ObserveRecordingModeUseCase(settings),
        setRecordingMode = SetRecordingModeUseCase(recordings),
        observeOwnAlerts = ObserveOwnAlertsUseCase(settings),
        setOwnAlerts = SetOwnAlertsUseCase(settings),
        setWatchInBackground = SetWatchInBackgroundUseCase(settings),
        takePicture = TakeCameraPictureUseCase(FakeFeeds(ending = true), onvif, FakeKeyframes(decodesVideo)),
        findStreamProblem = FindStreamProblemUseCase(feeds),
        learnStreamPaths = LearnStreamPathsUseCase(learned),
        observeCameras = ObserveCamerasUseCase(cameras),
        observeViewSettings = ObserveViewSettingsUseCase(settings),
    )

    private val device = dome

    private fun TestScope.failuresOf(editor: CameraEditorViewModel) =
        mutableListOf<ChangeFailure>().also { backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { editor.failures.toList(it) } }

    private fun found(editor: CameraEditorViewModel) = (editor.state.value.detection as StreamDetection.Found).streams

    private fun TestScope.foundCamera(stored: CameraRepository = cameras): CameraEditorViewModel {
        onvif.device = device
        return editor(stored = stored).also {
            it.updateForm { form -> form.copy(address = "192.168.1.20") }
            it.detect()
            advanceUntilIdle()
        }
    }

    @Test
    fun suggestsANameAndKeepsItUntilThereIsABetterOne() = runTest {
        val editor = foundCamera()
        assertTrue(editor.state.value.isFound)
        assertEquals("", editor.state.value.form.name)
        assertEquals("Acme Dome", editor.state.value.name)

        editor.updateForm { it.copy(name = "Front door") }
        assertEquals("Front door", editor.state.value.name)

        editor.updateForm { it.copy(name = "") }
        assertEquals("Acme Dome", editor.state.value.name)
    }

    @Test
    fun anotherAddressIsntCalledAfterTheCameraBeforeIt() = runTest {
        val editor = foundCamera()
        editor.updateForm { it.copy(password = "secret") }
        assertEquals("Acme Dome", editor.state.value.name)
        editor.updateForm { it.copy(address = "192.0.2.6") }
        assertEquals("", editor.state.value.name)
    }

    @Test
    fun anotherAddressTypedOverAFoundCamerasIsTheOnlyOneAsked() = runTest {
        val editor = editor(found = DiscoveredDevice("http://192.0.2.10/onvif/device_service", name = "Porch"))
        editor.updateForm { it.copy(address = "192.0.2.20", username = "admin", password = "secret") }
        editor.detect()
        advanceUntilIdle()
        assertEquals(setOf("192.0.2.20"), onvif.inspected.map { hostAndPort(it).first }.toSet())
    }

    @Test
    fun aFoundCameraOverIpv6IsAskedWhereItWasFound() = runTest {
        val url = "http://[2001:db8::10]:8899/onvif/service"
        val editor = editor(found = DiscoveredDevice(url))
        assertEquals("[2001:db8::10]", editor.state.value.form.address)
        editor.updateForm { it.copy(password = "secret") }
        editor.detect()
        assertEquals(url, onvif.inspected.first())
    }

    @Test
    fun stoppingTheSearchEndsIt() = runTest {
        onvif.device = device
        rtsp = Playing { awaitCancellation() }
        val editor = editor()
        editor.updateForm { it.copy(address = "192.168.1.20") }
        editor.detect()
        assertTrue(editor.state.value.isDetecting)

        editor.stopDetecting()
        assertFalse(editor.state.value.isDetecting)
        assertNull(editor.state.value.trying)
    }

    @Test
    fun anotherAddressIsntTurnedThroughTheWebControlsOfTheCameraBeforeIt() = runTest {
        web.found = WebPtz(WebPtzBrand.Hikvision, "http://192.168.1.20")
        val editor = foundCamera()
        editor.findWebControls()
        editor.updateForm { it.copy(password = "secret") }
        assertEquals(web.found, editor.state.value.form.webPtz, "the same camera")
        editor.updateForm { it.copy(address = "192.0.2.6") }
        assertNull(editor.state.value.form.webPtz)
    }

    @Test
    fun anotherAddressEndsTheSearchForWebControls() = runTest {
        web.found = WebPtz(WebPtzBrand.Hikvision, "http://192.168.1.20")
        web.takes = 2.seconds
        val editor = foundCamera()
        editor.findWebControls()
        editor.updateForm { it.copy(address = "192.0.2.6") }
        assertNull(editor.state.value.webPtzSearch)
        advanceUntilIdle()
        assertNull(editor.state.value.form.webPtz)
    }

    @Test
    fun aSearchUnderWayDoesntReplaceTheFullAddressTyped() = runTest {
        onvif.device = device
        rtsp = Playing {
            delay(4.seconds)
            played(1920, 1080)
        }
        val editor = editor()
        editor.updateForm { it.copy(address = "192.168.1.20") }
        editor.detect()
        editor.setAdvanced(true)
        editor.updateForm { it.withUrl("rtsp://192.0.2.6/live") }
        advanceUntilIdle()
        assertEquals("rtsp://192.0.2.6/live", editor.state.value.form.url)
        assertFalse(editor.state.value.isDetecting)
    }

    @Test
    fun anotherHostInTheFullAddressForgetsTheCameraBeforeIt() = runTest {
        web.found = WebPtz(WebPtzBrand.Hikvision, "http://192.168.1.20")
        val editor = foundCamera()
        editor.selectStream(found(editor).first().copy(trial = StreamTrial.NoPicture))
        editor.findWebControls()
        editor.setAdvanced(true)
        val before = editor.state.value
        editor.updateForm { it.withUrl("rtsp://192.168.1.20:8554/other") }
        assertEquals(before.copy(form = before.form.copy(url = "rtsp://192.168.1.20:8554/other")), editor.state.value, "another port and path")

        editor.updateForm { it.withUrl("rtsp://192.0.2.6/live") }
        val state = editor.state.value
        assertEquals("rtsp://192.0.2.6/live", state.form.url)
        assertEquals("", state.form.previewUrl)
        assertNull(state.form.webPtz)
        assertNull(state.onvif)
        assertNull(state.detection)
        assertNull(state.selectedStream)
        assertEquals("", state.name)
    }

    @Test
    fun aGridStreamTypedForTheNewHostStays() = runTest {
        val editor = editor()
        editor.updateForm { it.copy(address = "192.0.2.5") }
        editor.setAdvanced(true)
        editor.updateForm { it.copy(previewUrl = "rtsp://192.0.2.6/sub") }
        editor.updateForm { it.withUrl("rtsp://192.0.2.6/main") }
        assertEquals("rtsp://192.0.2.6/sub", editor.state.value.form.previewUrl)
    }

    @Test
    fun webControlsLeftFromTheCameraBeforeGoWithItsHost() = runTest {
        web.found = WebPtz(WebPtzBrand.Hikvision, "http://192.168.1.20")
        val editor = foundCamera()
        editor.findWebControls()
        editor.findAnother()
        editor.setAdvanced(true)
        editor.updateForm { it.withUrl("rtsp://192.0.2.6/live") }
        assertNull(editor.state.value.form.webPtz)

        // And the other way round: found at the full address, then back to the first one's.
        web.found = WebPtz(WebPtzBrand.Hikvision, "http://192.0.2.6")
        editor.findWebControls()
        editor.setAdvanced(false)
        assertNull(editor.state.value.form.webPtz)
        assertEquals("", editor.state.value.form.url)
    }

    @Test
    fun goingBackToAFoundCamerasAddressDropsTheFullOneTypedForAnother() = runTest {
        val editor = editor(found = DiscoveredDevice("http://192.0.2.10/onvif/device_service"))
        editor.setAdvanced(true)
        editor.updateForm { it.withUrl("rtsp://192.0.2.6/live").copy(previewUrl = "rtsp://192.0.2.6/sub") }
        editor.setAdvanced(false)
        val state = editor.state.value
        assertEquals("192.0.2.10", state.form.address)
        assertEquals("", state.form.url)
        assertEquals("", state.form.previewUrl)
        assertFalse(state.isConnected)
    }

    @Test
    fun goingBackToABlankAddressKeepsTheCameraTyped() = runTest {
        val editor = editor()
        editor.setAdvanced(true)
        editor.updateForm { it.withUrl("rtsp://192.0.2.6/live") }
        editor.chooseWebPtz(WebPtzBrand.Hikvision)
        val typed = editor.state.value
        editor.setAdvanced(false)
        assertEquals(typed.copy(isAdvanced = false), editor.state.value)
    }

    @Test
    fun aChosenStreamOnAnotherHostStaysWithItsCamera() = runTest {
        // The host in use is the address typed, whatever host the stream chosen is on.
        onvif.device = device
        val editor = editor()
        editor.updateForm { it.copy(address = "camera.example") }
        editor.detect()
        advanceUntilIdle()
        editor.selectStream(found(editor).single { it.isSubStream })
        assertEquals("rtsp://192.168.1.20/sub", editor.state.value.form.url)
        assertEquals("sub", editor.state.value.onvif?.profileToken)
    }

    @Test
    fun webControlsAreLookedForAtTheFullAddressTyped() = runTest {
        val editor = editor()
        editor.updateForm { it.copy(address = "https://192.0.2.5") }
        // A brand's address is on RTSPS: the HTTPS typed for the same camera still counts.
        editor.chooseBrand(null)
        editor.findWebControls()
        editor.chooseWebPtz(WebPtzBrand.Foscam)
        assertEquals("https://192.0.2.5", editor.state.value.form.webPtz?.url)

        editor.updateForm { it.withUrl("rtsp://192.0.2.6/live") }
        editor.findWebControls()
        editor.chooseWebPtz(WebPtzBrand.Hikvision)
        assertEquals("http://192.0.2.6", editor.state.value.form.webPtz?.url)
        assertEquals(listOf("192.0.2.5", "192.0.2.6"), web.searched)
    }

    @Test
    fun anotherHostInTheFullAddressEndsTheSearchForWebControls() = runTest {
        web.found = WebPtz(WebPtzBrand.Hikvision, "http://192.168.1.20")
        web.takes = 2.seconds
        val editor = foundCamera()
        editor.findWebControls()
        editor.setAdvanced(true)
        editor.updateForm { it.withUrl("rtsp://192.0.2.6/live") }
        assertNull(editor.state.value.webPtzSearch)
        advanceUntilIdle()
        assertNull(editor.state.value.form.webPtz)
    }

    @Test
    fun anotherHostForASavedCameraEndsTheSearchForWebControls() = runTest {
        web.found = WebPtz(WebPtzBrand.Hikvision, "http://192.168.1.20")
        web.takes = 2.seconds
        cameras.cameras.value = listOf(Camera(CameraId("a"), "Door", StreamSource.Rtsp("rtsp://192.168.1.20/live")))
        val editor = editor(CameraId("a"))
        editor.findWebControls()
        editor.updateForm { it.withUrl("rtsp://192.0.2.6/live") }
        assertNull(editor.state.value.webPtzSearch)
        advanceUntilIdle()
        assertNull(editor.state.value.form.webPtz)
    }

    @Test
    fun aScannedCamerasNameGoesWithItsHost() = runTest {
        val editor = editor(found = DiscoveredDevice("http://192.0.2.10/onvif/device_service", name = "Porch"))
        editor.setAdvanced(true)
        assertEquals("Porch", editor.state.value.name)
        editor.updateForm { it.withUrl("rtsp://192.0.2.6/live") }
        assertEquals("", editor.state.value.name)
    }

    @Test
    fun knowsTheOtherCamerasNamesAndGroups() = runTest {
        cameras.save(camera("1").copy(name = "Garden ", group = "Outside"))
        cameras.save(camera("2").copy(name = "Hall", group = "Inside"))
        val editor = editor(CameraId("2"))
        assertEquals(setOf("garden"), editor.state.value.takenNames)
        assertEquals(listOf("Outside"), editor.state.value.groups)
    }

    @Test
    fun suggestsGroupsInTheOrderTheyWerePutIn() = runTest {
        cameras.save(camera("1").copy(group = "Attic"))
        cameras.save(camera("2").copy(group = "Garage"))
        settings.updateViewSettings { it.copy(groupOrder = listOf("Garage", "Attic")) }
        assertEquals(listOf("Garage", "Attic"), editor().state.value.groups)
    }

    @Test
    fun aStreamThatRefusesTheSignInIsSaidBeforeItsSaved() = runTest {
        onvif.device = device
        feeds.feed = flowOf(CameraFeed.Connecting, CameraFeed.Failed(FeedFailure.WrongPassword))
        val editor = editor()
        editor.updateForm { it.copy(address = "192.168.1.20") }
        editor.detect()
        advanceUntilIdle()
        assertEquals(FeedFailure.WrongPassword, editor.streamProblem())
    }

    @Test
    fun aPastedPasswordIsNeverPartOfTheName() = runTest {
        val editor = editor()
        editor.updateForm { it.copy(address = "rtsp://admin:hunter22@192.0.2.5:8554/live") }
        editor.typeStreamUrl(StreamRole.FullScreen, "rtsp://192.0.2.5:8554/live")
        assertEquals("192.0.2.5", editor.state.value.name)
    }

    @Test
    fun theAddressTypedStartsTheFullOne() = runTest {
        fun full(address: String, port: String = "") = editor().run {
            updateForm { it.copy(address = address, port = port) }
            setAdvanced(true)
            state.value.form
        }
        assertEquals("rtsp://192.0.2.5:554/", full("192.0.2.5").url)
        assertEquals("rtsp://192.0.2.5:8554/", full("192.0.2.5", port = "8554").url)
        assertEquals("", full("").url)
        assertEquals("", full("rtsp://admin:pa/ss@192.0.2.5/live").url, "a password it can't tell from the path")
        assertEquals("rtsp://192.0.2.5:8554/live", full("rtsp://192.0.2.5/live", port = "8554").url)
        assertEquals("rtsp://192.0.2.5:8554?inst=1", full("rtsp://192.0.2.5?inst=1", port = "8554").url)
        assertEquals("rtsp://192.0.2.5:554?inst=1", full("rtsp://192.0.2.5:554?inst=1", port = "8554").url)

        val pasted = full("rtsp://admin:p%40ss@192.0.2.5/live")
        assertEquals("rtsp://192.0.2.5/live", pasted.url)
        assertEquals("admin" to "p@ss", pasted.username to pasted.password)
        assertEquals("rtsp://192.0.2.5/live", pasted.address, "where a password would show")

        val web = full("http://192.0.2.5:8080/video")
        assertEquals("http://192.0.2.5:8080/video", web.url)
        assertEquals(Protocol.Mjpeg, web.protocol)
    }

    @Test
    fun aPastedQuerysPasswordIsNeitherTheNameNorTheSignIn() = runTest {
        for (address in listOf("http://192.0.2.5?user=admin&pwd=hunter22", "http://192.0.2.5?user=admin&pwd=p@ss")) {
            val editor = editor()
            editor.updateForm { it.copy(address = address) }
            editor.detect()
            editor.typeStreamUrl(StreamRole.FullScreen, "http://192.0.2.5/video")

            assertEquals("192.0.2.5", editor.state.value.name)
            assertEquals(listOf(address, "", ""), editor.state.value.form.let { listOf(it.address, it.username, it.password) })
        }
    }

    @Test
    fun aPastedSignInIsTheOneMeant() = runTest {
        val editor = editor()
        fun after(address: String): List<String> {
            editor.updateForm { it.copy(address = address) }
            editor.detect()
            return editor.state.value.form.let { listOf(it.address, it.username, it.password) }
        }
        assertEquals(listOf("rtsp://192.0.2.5/live", "admin", "wrong"), after("rtsp://admin:wrong@192.0.2.5/live"))
        assertEquals(listOf("rtsp://192.0.2.5/live", "admin", "right"), after("rtsp://admin:right@192.0.2.5/live"), "corrected")
        assertEquals(listOf("rtsp://192.0.2.5/live", "admin", "right"), after("rtsp://admin@192.0.2.5/live"), "without a password")
        assertEquals(listOf("192.0.2.5:554/live", "viewer", "other"), after("viewer:other@192.0.2.5:554/live"), "without its start")
    }

    @Test
    fun goingBackTakesAwayOnlyTheAddressFilledIn() = runTest {
        val editor = editor()
        editor.updateForm { it.copy(address = "192.0.2.5") }
        editor.setAdvanced(true)
        editor.setAdvanced(false)
        assertEquals("", editor.state.value.form.url)

        editor.setAdvanced(true)
        editor.updateForm { it.withUrl("rtsp://192.0.2.5/live") }
        editor.setAdvanced(false)
        assertEquals("rtsp://192.0.2.5/live", editor.state.value.form.url)
    }

    @Test
    fun theSameMistakeIsPointedOutEachTime() = runTest {
        val editor = editor()
        editor.setAdvanced(true)
        editor.updateForm { it.withUrl("rtsp://192.0.2.5/live") }
        repeat(2) {
            editor.save()
            advanceUntilIdle()
            assertTrue(ValidationError.BlankName in editor.state.value.errors)
            assertEquals(it + 1, editor.state.value.refusals)
        }
    }

    @Test
    fun aCameraIsOnlyAskedAgainOnceItsSignInIsTyped() = runTest {
        var opened = 0
        feeds.feed = flow {
            opened++
            emit(CameraFeed.Failed(FeedFailure.WrongPassword))
        }
        val editor = editor()
        editor.setAdvanced(true)
        editor.updateForm { it.copy(protocol = Protocol.Rtsp, url = "rtsp://192.0.2.20/live") }
        assertEquals(FeedFailure.WrongPassword, editor.streamProblem())
        assertEquals(1, opened)

        // Typing on cancels the look, as the preview does.
        editor.updateForm { it.copy(username = "admin", password = "a") }
        val typing = launch { editor.streamProblem() }
        advanceTimeBy(1.seconds)
        typing.cancel()
        assertEquals(1, opened)

        editor.updateForm { it.copy(password = "admin") }
        assertEquals(FeedFailure.WrongPassword, editor.streamProblem())
        assertEquals(2, opened)
        // The same sign-in again, as for the video after the picture, is asked at once.
        val again = async { editor.streamProblem() }
        runCurrent()
        assertEquals(3, opened)
        again.await()
    }

    @Test
    fun aStreamDetectionJustTriedIsNotOpenedAgainForItsProblem() = runTest {
        onvif.device = device
        rtsp = Playing { played(1920, 1080) }
        feeds.feed = flowOf(CameraFeed.Connecting, CameraFeed.Failed(FeedFailure.WrongPassword))
        val editor = editor()
        editor.updateForm { it.copy(address = "192.168.1.20") }
        editor.detect()
        advanceUntilIdle()
        assertNull(editor.streamProblem())

        // An address typed over it is the user's, never tried.
        editor.updateForm { it.copy(url = "rtsp://192.168.1.20/other") }
        assertEquals(FeedFailure.WrongPassword, editor.streamProblem())
    }

    @Test
    fun aTypedUrlStaysThroughAnotherSearchAndEndsTheWarning() = runTest {
        onvif.device = device
        rtsp = Playing { StreamTrial.NoPicture }
        val editor = editor()
        editor.updateForm { it.copy(address = "192.168.1.20") }
        editor.detect()
        advanceUntilIdle()

        editor.typeStreamUrl(StreamRole.FullScreen, "rtsp://192.168.1.20/typed")
        assertFalse(editor.state.value.isMissing(StreamRole.FullScreen))
        assertTrue(editor.state.value.isConnected)
        assertEquals("Acme Dome", editor.state.value.name)
        editor.detect()
        advanceUntilIdle()

        assertEquals("rtsp://192.168.1.20/typed", editor.state.value.form.url)
        assertFalse(editor.state.value.isMissing(StreamRole.FullScreen))
        assertTrue(editor.state.value.isMissing(StreamRole.Grids))
    }

    @Test
    fun aCameraWithNoStreamCantBeSaved() = runTest {
        onvif.device = device
        rtsp = Playing { StreamTrial.NoPicture }
        val editor = editor()
        editor.updateForm { it.copy(address = "192.168.1.20", name = "Porch") }
        editor.detect()
        advanceUntilIdle()

        editor.save()
        advanceUntilIdle()
        assertTrue(ValidationError.InvalidUrl in editor.state.value.errors)
        assertFalse(editor.state.value.isSaved)
        assertTrue(cameras.cameras.value.isEmpty())
    }

    @Test
    fun aTypedStreamThatPlaysIsLearnedForTheModelWithoutItsAddressOrSignIn() = runTest {
        onvif.device = device
        rtsp = Playing { StreamTrial.NoPicture }
        feeds.feed = flowOf(CameraFeed.PlatformPlayback("rtsp://192.168.1.20/typed"))
        val editor = editor()
        editor.updateForm { it.copy(address = "192.168.1.20", username = "admin", password = "hunter22", name = "Porch") }
        editor.detect()
        advanceUntilIdle()
        editor.typeStreamUrl(StreamRole.FullScreen, "rtsp://admin:hunter22@192.168.1.20:8554/live/main?pwd=hunter22")
        editor.typeStreamUrl(StreamRole.Grids, "rtsp://192.168.1.20:8554/live/sub")

        // Not until the preview has seen it play.
        assertNull(editor.state.value.pathsToShare)
        assertNull(editor.streamProblem())
        val paths = StreamPaths("/live/main?pwd={password}", "/live/sub", 8554)
        assertEquals(PathsToShare(CameraModel("Acme", "Dome"), paths), editor.state.value.pathsToShare)

        editor.save()
        advanceUntilIdle()
        assertEquals(mapOf(CameraModel("Acme", "Dome") to listOf(paths)), learned.all)
    }

    @Test
    fun aStreamDetectionFoundIsNeitherSharedNorLearned() = runTest {
        onvif.device = device
        rtsp = Playing { played(1920, 1080) }
        feeds.feed = flowOf(CameraFeed.PlatformPlayback("rtsp://192.168.1.20/main"))
        val editor = editor()
        editor.updateForm { it.copy(address = "192.168.1.20") }
        editor.detect()
        advanceUntilIdle()
        assertNull(editor.streamProblem())

        // Vigil finds it again by itself: there's nothing to tell others.
        assertNull(editor.state.value.pathsToShare)
        editor.save()
        advanceUntilIdle()
        assertTrue(editor.state.value.isSaved)
        assertTrue(learned.all.isEmpty())
    }

    @Test
    fun aStreamChosenAfterItFailedIsTestedAgainAndNeitherSharedNorLearned() = runTest {
        onvif.device = device
        rtsp = Playing { url -> if (url.endsWith("/main")) played(1920, 1080) else StreamTrial.NoPicture }
        feeds.feed = flowOf(CameraFeed.Connecting, CameraFeed.Failed(FeedFailure.NotAllowed))
        val editor = editor()
        editor.updateForm { it.copy(address = "192.168.1.20", name = "Porch") }
        editor.detect()
        advanceUntilIdle()
        editor.selectStream(found(editor).single { it.source.url.endsWith("/sub") })

        assertEquals(FeedFailure.NotAllowed, editor.streamProblem())
        assertNull(editor.state.value.pathsToShare)
    }

    @Test
    fun aTypedStreamTheCameraDoesntSayTheModelOfIsNotLearned() = runTest {
        onvif.device = device.copy(model = null)
        rtsp = Playing { StreamTrial.NoPicture }
        feeds.feed = flowOf(CameraFeed.PlatformPlayback("rtsp://192.168.1.20/typed"))
        val editor = editor()
        editor.updateForm { it.copy(address = "192.168.1.20", name = "Porch") }
        editor.detect()
        advanceUntilIdle()
        editor.typeStreamUrl(StreamRole.FullScreen, "rtsp://192.168.1.20/typed")
        editor.streamProblem()

        assertNull(editor.state.value.pathsToShare)
        editor.save()
        advanceUntilIdle()
        assertTrue(learned.all.isEmpty())
    }

    @Test
    fun anotherAddressOrSignInForgetsWhatWasFound() = runTest {
        onvif.device = device
        val editor = editor()
        editor.updateForm { it.copy(address = "192.168.1.20") }
        editor.detect()
        advanceUntilIdle()

        editor.updateForm { it.copy(name = "Porch") }
        assertEquals("rtsp://192.168.1.20/main", editor.state.value.form.url)

        editor.updateForm { it.copy(password = "other") }
        val state = editor.state.value
        assertEquals("", state.form.url)
        assertEquals("", state.form.previewUrl)
        assertNull(state.detection)
        assertNull(state.selectedStream)
        assertNull(state.onvif)
        assertFalse(state.isConnected)
    }

    @Test
    fun aBrandFillsInItsUsualAddresses() = runTest {
        val editor = editor()
        editor.updateForm { it.copy(address = "192.168.1.20") }
        editor.chooseBrand(CameraBrand.all.first { it.name.startsWith("Hikvision") })

        val state = editor.state.value
        assertEquals(Protocol.Rtsp, state.form.protocol)
        assertEquals("rtsp://192.168.1.20:554/Streaming/Channels/101", state.form.url)
        assertEquals("rtsp://192.168.1.20:554/Streaming/Channels/102", state.form.previewUrl)
        assertTrue(state.isAdvanced)
    }

    @Test
    fun aBrandKeepsACameraOnRtsps() = runTest {
        val editor = editor()
        editor.updateForm { it.copy(address = "rtsps://192.0.2.5") }
        // Foscam's own port is for plain RTSP.
        editor.chooseBrand(CameraBrand.all.first { it.name == "Foscam" })
        assertEquals("rtsps://192.0.2.5:322/videoMain", editor.state.value.form.url)
        assertEquals("rtsps://192.0.2.5:322/videoSub", editor.state.value.form.previewUrl)

        editor.updateForm { it.copy(address = "rtsps://192.0.2.5:8322") }
        editor.chooseBrand(CameraBrand.all.first { it.name.startsWith("Hikvision") })
        assertEquals("rtsps://192.0.2.5:8322/Streaming/Channels/101", editor.state.value.form.url)
    }

    @Test
    fun aPortTypedWithHttpsIsntTheStreams() = runTest {
        val editor = editor()
        editor.updateForm { it.copy(address = "https://192.0.2.5:8443") }
        editor.chooseBrand(CameraBrand.all.first { it.name == "Foscam" })
        assertEquals("rtsps://192.0.2.5:322/videoMain", editor.state.value.form.url)
    }

    @Test
    fun aPortTypedWithHttpIsntTheStreams() = runTest {
        val editor = editor()
        editor.updateForm { it.copy(address = "http://192.0.2.5:8080") }
        editor.chooseBrand(CameraBrand.all.first { it.name == "Foscam" })
        assertEquals("rtsp://192.0.2.5:88/videoMain", editor.state.value.form.url)
    }

    @Test
    fun aFoundCamerasWebPortIsntTheStreams() = runTest {
        val editor = editor(found = DiscoveredDevice("http://192.0.2.10:8000/onvif/device_service"))
        editor.chooseBrand(CameraBrand.all.first { it.name == "Foscam" })
        assertEquals("rtsp://192.0.2.10:88/videoMain", editor.state.value.form.url)
    }

    @Test
    fun aFoundCamerasWebPortIsntSearchedForStreams() = runTest {
        val described = mutableListOf<String>()
        rtsp = object : RtspProbeRepository {
            override val isSupported = true
            override val isPlayable = true
            override suspend fun probe(url: String, credentials: Credentials?): RtspProbeResult {
                described += url
                return RtspProbeResult.NotFound
            }
            override suspend fun tryOut(url: String, credentials: Credentials?): StreamTrial = StreamTrial.NoPicture
        }
        val editor = editor(found = DiscoveredDevice("http://192.0.2.10:8000/onvif/device_service"))
        editor.detect()
        advanceUntilIdle()

        assertTrue(described.isNotEmpty())
        assertTrue(described.none { ":8000/" in it }, described.toString())
    }

    @Test
    fun aFoundStreamsPortIsKept() = runTest {
        val editor = editor(found = DiscoveredDevice("rtsp://192.0.2.11:8554", name = "Phone"))
        editor.chooseBrand(null)
        assertEquals("rtsp://192.0.2.11:8554/", editor.state.value.form.url)
    }

    @Test
    fun anUnlistedBrandGetsTheCameraAlone() = runTest {
        val editor = editor()
        editor.updateForm { it.copy(address = "[fe80::1]", port = "8554") }
        editor.chooseBrand(null)

        assertEquals("rtsp://[fe80::1]:8554/", editor.state.value.form.url)
        assertEquals("", editor.state.value.form.previewUrl)
    }

    @Test
    fun motionOffStopsRecordingOnMotion() = runTest {
        val editor = editor()
        editor.updateForm { it.copy(motion = it.motion.copy(enabled = true), recording = RecordingMode.Motion) }
        editor.updateForm { it.copy(motion = it.motion.copy(enabled = false)) }
        assertEquals(RecordingMode.Off, editor.state.value.form.recording)
    }

    @Test
    fun recordingOnMotionTurnsMotionOn() = runTest {
        val editor = editor()
        editor.updateForm { it.copy(recording = RecordingMode.Motion) }
        assertTrue(editor.state.value.form.motion.enabled)
    }

    @Test
    fun recordingAlwaysLeavesMotionAsItWas() = runTest {
        val editor = editor()
        editor.updateForm { it.copy(recording = RecordingMode.Always) }
        assertFalse(editor.state.value.form.motion.enabled)
    }

    @Test
    fun videoThatCantBeWatchedStopsRecordingOnMotion() = runTest {
        val editor = editor()
        editor.setAdvanced(true)
        editor.updateForm { it.copy(protocol = Protocol.Mjpeg, recording = RecordingMode.Motion) }
        editor.updateForm { it.copy(protocol = Protocol.Rtsp) }
        assertEquals(RecordingMode.Off, editor.state.value.form.recording)
    }

    @Test
    fun videoThatCantBeWatchedAndBackRecordsOnMotionAgain() = runTest {
        val editor = editor()
        editor.setAdvanced(true)
        editor.updateForm { it.copy(protocol = Protocol.Mjpeg, recording = RecordingMode.Motion) }
        editor.updateForm { it.copy(protocol = Protocol.Rtsp) }
        editor.updateForm { it.copy(protocol = Protocol.Mjpeg) }
        assertEquals(RecordingMode.Motion, editor.state.value.form.recording)
    }

    @Test
    fun aBrandWhoseVideoCantBeWatchedStopsRecordingOnMotion() = runTest {
        val editor = editor()
        editor.updateForm { it.copy(address = "192.168.1.20", protocol = Protocol.Mjpeg, recording = RecordingMode.Motion) }
        editor.chooseBrand(CameraBrand.all.first())
        assertEquals(RecordingMode.Off, editor.state.value.form.recording)
    }

    @Test
    fun motionIsSpottedInPicturesOrByTheCamera() = runTest {
        val editor = editor()
        editor.setAdvanced(true)
        editor.updateForm { it.copy(protocol = Protocol.Mjpeg) }
        assertTrue(editor.state.value.canSpotMotion)
        editor.updateForm { it.copy(protocol = Protocol.Rtsp) }
        assertFalse(editor.state.value.canSpotMotion)
    }

    @Test
    fun videoIsWatchedWhereItCanBeDecoded() = runTest {
        decodesVideo = true
        val editor = editor()
        editor.updateForm { it.copy(protocol = Protocol.Rtsp) }
        assertTrue(editor.state.value.canSpotMotion)
    }

    @Test
    fun aCameraWithItsOwnEventsSpotsMotion() = runTest {
        cameras.cameras.value = listOf(
            Camera(CameraId("a"), "Door", StreamSource.Rtsp("rtsp://door"), onvif = OnvifBinding("http://door/onvif", "main", supportsPtz = false)),
        )
        val editor = editor(CameraId("a"))
        advanceUntilIdle()
        assertTrue(editor.state.value.canSpotMotion)
    }

    private val plainOnvif = OnvifBinding("http://door/onvif", "main", supportsPtz = false)

    /** A stored camera at [url] with ONVIF on plain HTTP, recording on the motion its events tell of. */
    private fun TestScope.doorOn(url: String): CameraEditorViewModel {
        cameras.cameras.value = listOf(Camera(CameraId("a"), "Door", StreamSource.Rtsp(url), onvif = plainOnvif))
        settings.state.value = settings.state.value.copy(recording = mapOf(CameraId("a") to RecordingMode.Motion))
        return editor(CameraId("a")).also { advanceUntilIdle() }
    }

    @Test
    fun aCameraMovedToRtspsForgetsItsOnvifOnPlainHttp() = runTest {
        val editor = doorOn("rtsp://door/main")

        editor.updateForm { it.copy(url = "rtsps://door/main") }
        assertEquals(RecordingMode.Off, editor.state.value.form.recording, "nothing is left to spot motion")
        editor.save()
        advanceUntilIdle()

        assertNull(cameras.cameras.value.single().onvif)
        assertNull(settings.state.value.recording[CameraId("a")], "off")
    }

    @Test
    fun aCameraMovedToRtspsAndBackKeepsItsOnvif() = runTest {
        val editor = doorOn("rtsp://door/main")

        editor.updateForm { it.copy(url = "rtsps://door/main") }
        editor.updateForm { it.copy(url = "rtsp://door/main") }
        assertEquals(RecordingMode.Motion, editor.state.value.form.recording)
        assertFalse(editor.state.value.hasChanges)
        editor.save()
        advanceUntilIdle()

        assertEquals(plainOnvif, cameras.cameras.value.single().onvif)
        assertEquals(RecordingMode.Motion, settings.state.value.recording[CameraId("a")])
    }

    @Test
    fun aCameraAlreadyOnRtspsKeepsItsOnvifAsItWas() = runTest {
        // As one added by a plain address can be, when its ONVIF named an RTSPS stream.
        val editor = doorOn("rtsps://door/main")

        assertFalse(editor.state.value.hasChanges)
        assertEquals(RecordingMode.Motion, editor.state.value.form.recording)
        editor.updateForm { it.copy(name = "Front door") }
        editor.save()
        advanceUntilIdle()

        assertEquals(plainOnvif, cameras.cameras.value.single().onvif)
        assertEquals(RecordingMode.Motion, settings.state.value.recording[CameraId("a")])
    }

    @Test
    fun aCameraMovedToAnotherHostForgetsItsOnvifThere() = runTest {
        val editor = doorOn("rtsp://door/main")

        editor.updateForm { it.copy(url = "rtsp://gate/main") }
        assertEquals(RecordingMode.Off, editor.state.value.form.recording, "nothing is left to spot motion")
        editor.save()
        advanceUntilIdle()

        assertNull(cameras.cameras.value.single().onvif)
        assertNull(settings.state.value.recording[CameraId("a")], "off")
    }

    @Test
    fun aCameraMovedToAnotherHostAndBackKeepsItsOnvif() = runTest {
        val editor = doorOn("rtsp://door/main")

        editor.updateForm { it.copy(url = "rtsp://gate/main") }
        editor.updateForm { it.copy(url = "rtsp://door/main") }
        assertFalse(editor.state.value.hasChanges)
        editor.updateForm { it.copy(url = "rtsp://gate/main") }
        editor.updateForm { it.copy(url = "rtsp://DOOR/main") }
        assertEquals(RecordingMode.Motion, editor.state.value.form.recording)
        editor.save()
        advanceUntilIdle()

        assertEquals(plainOnvif, cameras.cameras.value.single().onvif)
        assertEquals(RecordingMode.Motion, settings.state.value.recording[CameraId("a")])
    }

    @Test
    fun recordingTurnedOffByHandStaysOffWhenMotionCanBeSpottedAgain() = runTest {
        val editor = doorOn("rtsp://door/main")

        editor.updateForm { it.copy(url = "rtsp://gate/main") }
        editor.updateForm { it.copy(recording = RecordingMode.Always) }
        editor.updateForm { it.copy(recording = RecordingMode.Off) }
        editor.updateForm { it.copy(url = "rtsp://door/main") }

        assertEquals(RecordingMode.Off, editor.state.value.form.recording)
    }

    @Test
    fun offChosenWhileItShowsOffStaysOffWhenMotionCanBeSpottedAgain() = runTest {
        val editor = doorOn("rtsp://door/main")

        editor.updateForm { it.copy(url = "rtsp://gate/main") }
        editor.chooseRecording(RecordingMode.Off)
        editor.updateForm { it.copy(url = "rtsp://door/main") }

        assertEquals(RecordingMode.Off, editor.state.value.form.recording)
    }

    @Test
    fun aCameraWhoseOnvifIsOnAnotherHostKeepsItWhenNotMoved() = runTest {
        // As one added by a name whose ONVIF answered at its IP address.
        val binding = OnvifBinding("http://192.0.2.5/onvif", "main", supportsPtz = false)
        cameras.cameras.value = listOf(Camera(CameraId("a"), "Door", StreamSource.Rtsp("rtsp://door/main"), onvif = binding))
        val editor = editor(CameraId("a"))
        advanceUntilIdle()

        editor.updateForm { it.copy(name = "Front door") }
        editor.save()
        advanceUntilIdle()

        assertEquals(binding, cameras.cameras.value.single().onvif)
    }

    @Test
    fun aCameraOnTheSameHostAtAnotherPortKeepsItsOnvif() = runTest {
        val editor = doorOn("rtsp://door/main")

        editor.updateForm { it.copy(url = "rtsp://door:8554/sub") }
        editor.save()
        advanceUntilIdle()

        assertEquals(plainOnvif, cameras.cameras.value.single().onvif)
        assertEquals(RecordingMode.Motion, settings.state.value.recording[CameraId("a")])
    }

    @Test
    fun aCameraMovedToTheHostOfItsOnvifKeepsIt() = runTest {
        // As one added by a name whose ONVIF answered at its IP address.
        val binding = OnvifBinding("http://192.0.2.5/onvif", "main", supportsPtz = false)
        cameras.cameras.value = listOf(Camera(CameraId("a"), "Door", StreamSource.Rtsp("rtsp://door/main"), onvif = binding))
        val editor = editor(CameraId("a"))
        advanceUntilIdle()

        editor.updateForm { it.copy(url = "rtsp://192.0.2.5/main") }
        editor.save()
        advanceUntilIdle()

        assertEquals(binding, cameras.cameras.value.single().onvif)
    }

    /** A stored camera at `rtsp://door/main` with [preview] for grids and web controls at [webControls]. */
    private fun TestScope.doorWith(preview: String, webControls: String): CameraEditorViewModel {
        cameras.cameras.value = listOf(
            Camera(
                CameraId("a"),
                "Door",
                StreamSource.Rtsp("rtsp://door/main"),
                preview = StreamSource.Rtsp(preview),
                webPtz = WebPtz(WebPtzBrand.Hikvision, webControls),
            ),
        )
        return editor(CameraId("a")).also { advanceUntilIdle() }
    }

    @Test
    fun aCameraMovedToAnotherHostForgetsItsGridStreamAndWebControlsThere() = runTest {
        val editor = doorWith(preview = "rtsp://door/sub", webControls = "http://DOOR:8080")

        editor.updateForm { it.copy(url = "rtsp://gate/main") }
        assertEquals("", editor.state.value.form.previewUrl)
        assertNull(editor.state.value.form.webPtz)
        editor.updateForm { it.copy(url = "rtsp://door/main") }
        assertEquals("rtsp://door/sub", editor.state.value.form.previewUrl, "brought back")
        assertEquals(WebPtz(WebPtzBrand.Hikvision, "http://DOOR:8080"), editor.state.value.form.webPtz, "brought back")
        editor.updateForm { it.copy(url = "rtsp://gate/main") }
        editor.save()
        advanceUntilIdle()

        assertNull(cameras.cameras.value.single().preview)
        assertNull(cameras.cameras.value.single().webPtz)
    }

    @Test
    fun aCameraNotMovedKeepsItsGridStreamAndWebControls() = runTest {
        val editor = doorWith(preview = "rtsp://door/sub", webControls = "http://door")

        editor.updateForm { it.copy(url = "rtsp://door:8554/main") }
        editor.save()
        advanceUntilIdle()

        assertEquals(StreamSource.Rtsp("rtsp://door/sub"), cameras.cameras.value.single().preview)
        assertEquals(WebPtz(WebPtzBrand.Hikvision, "http://door"), cameras.cameras.value.single().webPtz)
    }

    @Test
    fun aHostTypoFixedKeepsTheGridStreamAndWebControls() = runTest {
        val editor = doorWith(preview = "rtsp://door/sub", webControls = "http://door")

        editor.updateForm { it.copy(url = "rtsp://doo/main") }
        editor.updateForm { it.copy(url = "rtsp://door/main") }

        assertEquals("rtsp://door/sub", editor.state.value.form.previewUrl)
        assertEquals(WebPtz(WebPtzBrand.Hikvision, "http://door"), editor.state.value.form.webPtz)
        assertFalse(editor.state.value.hasChanges)
    }

    @Test
    fun typingThroughTheHostOfAGridStreamKeepsIt() = runTest {
        cameras.cameras.value = listOf(
            Camera(CameraId("a"), "Door", StreamSource.Rtsp("rtsp://192.0.2.7/main"), preview = StreamSource.Rtsp("rtsp://192.0.2.1/sub")),
        )
        val editor = editor(CameraId("a"))
        advanceUntilIdle()

        editor.updateForm { it.copy(url = "rtsp://192.0.2./main") }
        editor.updateForm { it.copy(url = "rtsp://192.0.2.1/main") }
        editor.updateForm { it.copy(url = "rtsp://192.0.2.10/main") }

        assertEquals("rtsp://192.0.2.1/sub", editor.state.value.form.previewUrl)
    }

    @Test
    fun aCameraMovedToAnotherHostKeepsAGridStreamAndWebControlsOnAThird() = runTest {
        val editor = doorWith(preview = "rtsp://192.0.2.7/sub", webControls = "http://192.0.2.7")

        editor.updateForm { it.copy(url = "rtsp://gate/main") }
        editor.save()
        advanceUntilIdle()

        assertEquals(StreamSource.Rtsp("rtsp://192.0.2.7/sub"), cameras.cameras.value.single().preview)
        assertEquals(WebPtz(WebPtzBrand.Hikvision, "http://192.0.2.7"), cameras.cameras.value.single().webPtz)
    }

    @Test
    fun aCameraMovedToRtspsKeepsItsOnvifOnHttps() = runTest {
        val binding = OnvifBinding("https://door/onvif", "main", supportsPtz = false)
        cameras.cameras.value = listOf(Camera(CameraId("a"), "Door", StreamSource.Rtsp("rtsp://door/main"), onvif = binding))
        val editor = editor(CameraId("a"))
        advanceUntilIdle()

        editor.updateForm { it.copy(url = "rtsps://door/main") }
        editor.save()
        advanceUntilIdle()

        assertEquals(binding, cameras.cameras.value.single().onvif)
    }

    @Test
    fun aCameraMovedToRtspsForgetsItsGridStreamOnPlainRtsp() = runTest {
        val editor = doorWith(preview = "rtsp://door/sub", webControls = "http://door")

        editor.updateForm { it.copy(url = "rtsps://door/main") }
        assertEquals("", editor.state.value.form.previewUrl)
        editor.save()
        advanceUntilIdle()

        assertNull(cameras.cameras.value.single().preview)
    }

    @Test
    fun aCameraMovedToRtspsAndBackKeepsItsGridStream() = runTest {
        val editor = doorWith(preview = "rtsp://door/sub", webControls = "http://door")

        editor.updateForm { it.copy(url = "rtsps://door/main") }
        editor.updateForm { it.copy(url = "rtsp://door/main") }

        assertEquals("rtsp://door/sub", editor.state.value.form.previewUrl, "brought back")
        assertFalse(editor.state.value.hasChanges)
        editor.save()
        advanceUntilIdle()

        assertEquals(StreamSource.Rtsp("rtsp://door/sub"), cameras.cameras.value.single().preview)
    }

    @Test
    fun aCameraMovedToRtspsKeepsAGridStreamOnRtsps() = runTest {
        val editor = doorWith(preview = "rtsps://door/sub", webControls = "http://door")

        editor.updateForm { it.copy(url = "rtsps://door/main") }
        editor.save()
        advanceUntilIdle()

        assertEquals(StreamSource.Rtsp("rtsps://door/sub"), cameras.cameras.value.single().preview)
    }

    @Test
    fun aCameraMovedToRtspsForgetsAGridStreamOnPlainRtspOnAThirdHost() = runTest {
        val editor = doorWith(preview = "rtsp://192.0.2.7/sub", webControls = "http://door")

        editor.updateForm { it.copy(url = "rtsps://door/main") }

        assertEquals("", editor.state.value.form.previewUrl, "its password would still go in the clear")
    }

    @Test
    fun aCameraMovedToRtspsAndBackLeavesWebControlsClearedByHand() = runTest {
        val editor = doorWith(preview = "rtsp://door/sub", webControls = "http://door")

        editor.updateForm { it.copy(webPtz = null) }
        editor.updateForm { it.copy(url = "rtsps://door/main") }
        editor.updateForm { it.copy(url = "rtsp://door/main") }

        assertNull(editor.state.value.form.webPtz)
    }

    @Test
    fun webControlsRemovedByHandStayRemovedAfterAHostTypo() = runTest {
        val editor = doorWith(preview = "rtsp://door/sub", webControls = "http://door")

        editor.chooseWebPtz(null)
        editor.updateForm { it.copy(url = "rtsp://doo/main") }
        editor.updateForm { it.copy(url = "rtsp://door/main") }
        editor.save()
        advanceUntilIdle()

        assertNull(cameras.cameras.value.single().webPtz)
    }

    @Test
    fun aGridStreamClearedByHandStaysClearedAfterAHostTypo() = runTest {
        val editor = doorWith(preview = "rtsp://door/sub", webControls = "http://door")

        editor.updateForm { it.copy(previewUrl = "") }
        editor.updateForm { it.copy(url = "rtsp://doo/main") }
        editor.updateForm { it.copy(url = "rtsp://door/main") }

        assertEquals("", editor.state.value.form.previewUrl)
    }

    @Test
    fun aGridStreamEditedByHandComesBackAsEditedAfterAMoveAndBack() = runTest {
        val editor = doorWith(preview = "rtsp://door/sub", webControls = "http://door")

        editor.updateForm { it.copy(previewUrl = "rtsp://door/sub2") }
        editor.updateForm { it.copy(url = "rtsp://gate/main") }
        assertEquals("", editor.state.value.form.previewUrl)
        editor.updateForm { it.copy(url = "rtsp://door/main") }

        assertEquals("rtsp://door/sub2", editor.state.value.form.previewUrl)
    }

    @Test
    fun webControlsChosenAsNoneAfterAMoveStayNoneWhenItsPutBack() = runTest {
        val editor = doorWith(preview = "rtsp://door/sub", webControls = "http://door")

        editor.updateForm { it.copy(url = "rtsp://gate/main") }
        editor.chooseWebPtz(null)
        editor.updateForm { it.copy(url = "rtsp://door/main") }

        assertNull(editor.state.value.form.webPtz)
    }

    @Test
    fun aCameraMovedToRtspsForgetsItsWebControlsOnPlainHttp() = runTest {
        val editor = doorWith(preview = "rtsps://door/sub", webControls = "http://door")

        editor.updateForm { it.copy(url = "rtsps://door/main") }
        assertNull(editor.state.value.form.webPtz)
        editor.updateForm { it.copy(url = "rtsp://door/main") }
        assertEquals(WebPtz(WebPtzBrand.Hikvision, "http://door"), editor.state.value.form.webPtz, "brought back")
        editor.updateForm { it.copy(url = "rtsps://door/main") }
        editor.save()
        advanceUntilIdle()

        assertNull(cameras.cameras.value.single().webPtz)
    }

    @Test
    fun aCameraMovedThroughTwoOtherHostsAndBackGetsItsGridStreamAndWebControlsBack() = runTest {
        val editor = doorWith(preview = "rtsp://door/sub", webControls = "http://door")

        editor.updateForm { it.copy(url = "rtsp://gate/main") }
        editor.updateForm { it.copy(url = "rtsp://yard/main") }
        editor.updateForm { it.copy(url = "rtsp://door/main") }

        assertEquals("rtsp://door/sub", editor.state.value.form.previewUrl)
        assertEquals(WebPtz(WebPtzBrand.Hikvision, "http://door"), editor.state.value.form.webPtz)
        assertFalse(editor.state.value.hasChanges)
    }

    @Test
    fun aCameraMovedToRtspsOnAnotherHostAndBackGetsItsGridStreamAndWebControlsBack() = runTest {
        val editor = doorWith(preview = "rtsp://door/sub", webControls = "http://door")

        editor.updateForm { it.copy(url = "rtsps://gate/main") }
        assertEquals("", editor.state.value.form.previewUrl)
        assertNull(editor.state.value.form.webPtz)
        editor.updateForm { it.copy(url = "rtsp://door/main") }

        assertEquals("rtsp://door/sub", editor.state.value.form.previewUrl)
        assertEquals(WebPtz(WebPtzBrand.Hikvision, "http://door"), editor.state.value.form.webPtz)
        assertFalse(editor.state.value.hasChanges)
    }

    @Test
    fun aCameraMovedOffRtspsEndsTheSearchForWebControls() = runTest {
        cameras.cameras.value = listOf(Camera(CameraId("a"), "Door", StreamSource.Rtsp("rtsps://door/main")))
        web.found = WebPtz(WebPtzBrand.Hikvision, "https://door")
        web.takes = 2.seconds
        val editor = editor(CameraId("a"))
        advanceUntilIdle()

        editor.findWebControls()
        editor.updateForm { it.copy(url = "rtsp://door/main") }
        assertNull(editor.state.value.webPtzSearch)
        advanceUntilIdle()

        assertNull(editor.state.value.form.webPtz, "asked by the address before")
    }

    @Test
    fun aCameraMovedToRtspsKeepsItsWebControlsOnHttps() = runTest {
        val editor = doorWith(preview = "rtsps://door/sub", webControls = "https://door")

        editor.updateForm { it.copy(url = "rtsps://door/main") }
        editor.save()
        advanceUntilIdle()

        assertEquals(WebPtz(WebPtzBrand.Hikvision, "https://door"), cameras.cameras.value.single().webPtz)
    }

    @Test
    fun anMjpegCameraMovedToHttpsForgetsItsGridStreamOnPlainHttp() = runTest {
        cameras.cameras.value = listOf(
            Camera(CameraId("a"), "Door", StreamSource.Mjpeg("http://door/video"), preview = StreamSource.Mjpeg("http://door/small")),
        )
        val editor = editor(CameraId("a"))
        advanceUntilIdle()

        editor.updateForm { it.copy(url = "https://door/video") }
        editor.save()
        advanceUntilIdle()

        assertNull(cameras.cameras.value.single().preview)
    }

    @Test
    fun alertsSetHereReachNoOtherDevice() = runTest {
        // What paired devices used to share stays on the camera, as it was, for nobody.
        val shared = MotionSettings(enabled = true)
        cameras.cameras.value = listOf(Camera(CameraId("a"), "Nursery", StreamSource.Rtsp("rtsp://nursery"), motion = shared))
        settings.state.value = settings.state.value.copy(alertsTakenOver = true)
        val editor = editor(CameraId("a"))
        advanceUntilIdle()
        assertEquals(MotionSettings(), editor.state.value.form.motion, "this device asked for nothing yet")

        editor.updateForm { it.copy(motion = it.motion.copy(sound = SoundSensitivity.High)) }
        editor.save()
        advanceUntilIdle()

        assertEquals(shared, cameras.cameras.value.single().motion)
        assertEquals(MotionSettings(sound = SoundSensitivity.High), settings.state.value.ownAlerts[CameraId("a")])
    }

    @Test
    fun whatAlertedBeforeAlertsWereEachDevicesStillShows() = runTest {
        val shared = MotionSettings(enabled = true)
        cameras.cameras.value = listOf(Camera(CameraId("a"), "Nursery", StreamSource.Rtsp("rtsp://nursery"), motion = shared))
        val editor = editor(CameraId("a"))
        advanceUntilIdle()

        assertEquals(shared, editor.state.value.form.motion)
    }

    @Test
    fun turningAlertsOnKeepsThemComingWithVigilClosed() = runTest {
        cameras.cameras.value = listOf(Camera(CameraId("a"), "Nursery", StreamSource.Rtsp("rtsp://nursery")))
        val editor = editor(CameraId("a"))
        advanceUntilIdle()

        editor.updateForm { it.copy(motion = it.motion.copy(sound = SoundSensitivity.Medium)) }
        editor.save()
        advanceUntilIdle()

        assertTrue(settings.state.value.watchInBackground)
    }

    @Test
    fun alertsAlreadyOnLeaveWatchingWithVigilClosedAsTheUserSetIt() = runTest {
        // Turned off on purpose, say: saving the camera's name mustn't turn it back on.
        cameras.cameras.value = listOf(Camera(CameraId("a"), "Nursery", StreamSource.Rtsp("rtsp://nursery"), motion = MotionSettings(enabled = true)))
        val editor = editor(CameraId("a"))
        advanceUntilIdle()

        editor.updateForm { it.copy(name = "Baby") }
        editor.save()
        advanceUntilIdle()

        assertFalse(settings.state.value.watchInBackground)
    }

    @Test
    fun aSaveThatFailsSaysSoAndCanBeTriedAgain() = runTest {
        cameras.failing = true
        val editor = editor()
        val failures = failuresOf(editor)
        editor.setAdvanced(true)
        editor.updateForm { it.copy(name = "Door", url = "http://door/video") }
        val typed = editor.state.value.form
        editor.save()
        advanceUntilIdle()
        assertEquals(listOf(ChangeFailure.NotSaved), failures)
        assertEquals(typed, editor.state.value.form)
        assertFalse(editor.state.value.isSaving)
        assertFalse(editor.state.value.isSaved)

        cameras.failing = false
        editor.save()
        advanceUntilIdle()
        assertTrue(editor.state.value.isSaved)
        assertEquals(listOf(ChangeFailure.NotSaved), failures)
    }

    @Test
    fun aRecordingModeThatIsntSavedIsSaidAndTryingAgainAddsNoSecondCamera() = runTest {
        settings.failing = true
        val editor = editor()
        val failures = failuresOf(editor)
        editor.setAdvanced(true)
        editor.updateForm { it.copy(name = "Door", url = "http://door/video", recording = RecordingMode.Always) }
        editor.save()
        advanceUntilIdle()
        assertEquals(listOf(ChangeFailure.NotSaved), failures)
        assertFalse(editor.state.value.isSaving)
        assertFalse(editor.state.value.isSaved)

        settings.failing = false
        editor.save()
        advanceUntilIdle()
        assertTrue(editor.state.value.isSaved)
        assertEquals(mapOf(cameras.cameras.value.single().id to RecordingMode.Always), settings.state.value.recording)
    }

    /** Stored, but not its recording. The other is at the same host, on another port, as behind a router. */
    @Test
    fun anotherCameraFoundAfterOneWasHalfSavedDoesntReplaceIt() = runTest {
        val editor = foundCamera()
        editor.updateForm { it.copy(name = "Door", recording = RecordingMode.Always) }
        settings.failing = true
        editor.save()
        advanceUntilIdle()
        val first = cameras.cameras.value.single()

        settings.failing = false
        editor.findAnother()
        onvif.device = device.copy(profiles = device.profiles.map { it.copy(rtspUrl = it.rtspUrl?.replace("192.168.1.20", "192.168.1.20:8554")) })
        editor.updateForm { it.copy(name = "Garden", port = "8080") }
        editor.detect()
        advanceUntilIdle()
        assertTrue(editor.state.value.isFound)
        editor.save()
        advanceUntilIdle()
        assertEquals(listOf("Door", "Garden"), cameras.cameras.value.map { it.name })
        assertEquals(first, cameras.cameras.value.first())
    }

    @Test
    fun anotherFullAddressTypedAfterOneWasHalfSavedDoesntReplaceIt() = runTest {
        val editor = halfSaved()
        editor.updateForm { it.copy(name = "Garden", url = "http://garden/video") }
        editor.save()
        advanceUntilIdle()
        assertEquals(listOf("Door", "Garden"), cameras.cameras.value.map { it.name })
    }

    @Test
    fun anotherStreamOfTheSameHostDoesntReplaceTheOneHalfSaved() = runTest {
        val editor = halfSaved()
        editor.updateForm { it.copy(name = "Garden", url = "http://door/video?channel=2") }
        editor.save()
        advanceUntilIdle()
        assertEquals(listOf("http://door/video", "http://door/video?channel=2"), cameras.cameras.value.map { it.source.url })
    }

    @Test
    fun goingBackToTheAddressOfTheOneHalfSavedAddsNoSecondCamera() = runTest {
        val editor = halfSaved()
        editor.updateForm { it.copy(url = "http://garden/video") }
        editor.updateForm { it.copy(url = "http://door/video", group = "Front") }
        editor.save()
        advanceUntilIdle()
        assertEquals("Front", cameras.cameras.value.single().group)
    }

    /** The same address is the same camera, however its picture is asked for. */
    @Test
    fun aHalfSavedCamerasProtocolAndRefreshCanBeChangedOnTheSecondTry() = runTest {
        val editor = halfSaved()
        settings.failing = true
        editor.updateForm { it.copy(protocol = Protocol.Snapshot) }
        editor.save()
        advanceUntilIdle()
        settings.failing = false
        editor.updateForm { it.copy(refreshSeconds = "5") }
        editor.save()
        advanceUntilIdle()
        assertEquals(StreamSource.Snapshot("http://door/video", 5.seconds), cameras.cameras.value.single().source)
    }

    /** The editor after storing a camera at `http://door/video`, but not its recording. What's saved next is. */
    private fun TestScope.halfSaved(): CameraEditorViewModel {
        val editor = editor()
        editor.setAdvanced(true)
        editor.updateForm { it.copy(name = "Door", url = "http://door/video", recording = RecordingMode.Always) }
        settings.failing = true
        editor.save()
        advanceUntilIdle()
        settings.failing = false
        return editor
    }

    @Test
    fun aRecordingModeThatIsntSavedDoesntKeepTheAlertsFromBeing() = runTest {
        val full = object : SettingsRepository by settings {
            override suspend fun updateViewSettings(transform: (ViewSettings) -> ViewSettings) = error("Disk full")
        }
        val editor = editor(recordings = full)
        val failures = failuresOf(editor)
        editor.setAdvanced(true)
        editor.updateForm { it.copy(name = "Door", url = "http://door/video", motion = MotionSettings(enabled = true)) }
        editor.save()
        advanceUntilIdle()
        assertEquals(listOf(ChangeFailure.NotSaved), failures)
        assertFalse(editor.state.value.isSaved)
        assertTrue(settings.state.value.ownAlerts.getValue(cameras.cameras.value.single().id).enabled)
        assertTrue(settings.state.value.watchInBackground)
    }

    /** The [cameras], saved a second after it's asked for. */
    private val slow = object : CameraRepository by cameras {
        override suspend fun save(camera: Camera) = saveAll(listOf(camera))

        override suspend fun saveAll(cameras: List<Camera>) {
            delay(1.seconds)
            this@CameraEditorViewModelTest.cameras.saveAll(cameras)
        }
    }

    @Test
    fun savingTwiceAtOnceAddsOneCamera() = runTest {
        val editor = foundCamera(slow)
        editor.save()
        editor.save()
        advanceUntilIdle()
        assertEquals(1, cameras.cameras.value.size)
        assertTrue(editor.state.value.isSaved)
    }

    @Test
    fun addingEveryChannelTwiceAtOnceAddsThemOnce() = runTest {
        val editor = foundCamera(slow)
        editor.saveAllChannels()
        editor.saveAllChannels()
        advanceUntilIdle()
        assertEquals(1, cameras.cameras.value.size)
        assertTrue(editor.state.value.isSaved)

        // As the editor closes.
        editor.saveAllChannels()
        advanceUntilIdle()
        assertEquals(1, cameras.cameras.value.size)
    }

    @Test
    fun theCameraBeingSavedIsntLetGoOfForAnother() = runTest {
        val editor = foundCamera(slow)
        editor.save()
        editor.findAnother()
        assertTrue(editor.state.value.isFound)
        advanceUntilIdle()
        assertTrue(editor.state.value.isSaved)
    }

    @Test
    fun anotherAddressTypedWhileOneIsHalfSavedDoesntReplaceIt() = runTest {
        val editor = editor(stored = slow)
        val failures = failuresOf(editor)
        editor.setAdvanced(true)
        editor.updateForm { it.copy(name = "Door", url = "http://door/video", recording = RecordingMode.Always) }
        settings.failing = true
        editor.save()
        editor.updateForm { it.copy(name = "Garden", url = "http://garden/video") }
        advanceUntilIdle()
        assertEquals(listOf(ChangeFailure.NotSaved), failures)

        settings.failing = false
        editor.save()
        advanceUntilIdle()
        assertEquals(listOf("Door", "Garden"), cameras.cameras.value.map { it.name })
    }

    @Test
    fun aDeleteThatFailsSaysSoAndLeavesTheEditorOpen() = runTest {
        cameras.cameras.value = listOf(Camera(CameraId("a"), "Door", StreamSource.Mjpeg("http://door")))
        cameras.failing = true
        val editor = editor(CameraId("a"))
        val failures = failuresOf(editor)
        advanceUntilIdle()
        editor.delete()
        advanceUntilIdle()
        assertEquals(listOf(ChangeFailure.NotDeleted), failures)
        assertFalse(editor.state.value.isSaved)

        cameras.failing = false
        editor.delete()
        advanceUntilIdle()
        assertTrue(editor.state.value.isSaved)
    }

    @Test
    fun addingEveryChannelThatFailsSaysSoAndCanBeTriedAgain() = runTest {
        onvif.device = device
        cameras.failing = true
        val editor = editor()
        editor.updateForm { it.copy(address = "192.168.1.20") }
        editor.detect()
        advanceUntilIdle()
        val failures = failuresOf(editor)
        editor.saveAllChannels()
        advanceUntilIdle()
        assertEquals(listOf(ChangeFailure.NotSaved), failures)
        assertFalse(editor.state.value.isSaving)
        assertFalse(editor.state.value.isSaved)

        cameras.failing = false
        editor.saveAllChannels()
        advanceUntilIdle()
        assertTrue(editor.state.value.isSaved)
    }
}
