package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DeviceCameraInterruption
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import io.github.tiper.vigil.domain.model.DeviceCameraSettings
import io.github.tiper.vigil.domain.model.DeviceCameraStatus
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.chooseMode
import io.github.tiper.vigil.domain.model.chooseFrameRateRange
import io.github.tiper.vigil.domain.model.chooseNightFrameRateRange
import io.github.tiper.vigil.domain.model.CameraControls
import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.Exposure
import io.github.tiper.vigil.domain.model.LongExposure
import io.github.tiper.vigil.domain.model.DeviceCameraParameters
import io.github.tiper.vigil.domain.model.deviceCameraBitRate
import io.github.tiper.vigil.domain.model.deviceCameraModes
import io.github.tiper.vigil.domain.model.NightWatch
import io.github.tiper.vigil.domain.model.deviceCameraAddress
import io.github.tiper.vigil.domain.model.deviceCameraPreviewAddress
import io.github.tiper.vigil.domain.model.isValidDeviceCameraSignIn
import io.github.tiper.vigil.domain.model.newDeviceCameraPassword
import io.github.tiper.vigil.domain.repository.DeviceCameraRepository
import io.github.tiper.vigil.domain.usecase.AnnounceDeviceCameraUseCase
import io.github.tiper.vigil.domain.usecase.UpdateDeviceCameraUseCase
import io.github.tiper.vigil.domain.model.modesForStandIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest

class DeviceCameraTest {
    private class FakeDeviceCamera : DeviceCameraRepository {
        val settings = MutableStateFlow(DeviceCameraSettings(credentials = Credentials("vigil", "first-password"), cameraId = CameraId("this-phone")))
        override val status = MutableStateFlow<DeviceCameraStatus>(DeviceCameraStatus.Off)

        override fun observeSettings() = settings

        override suspend fun update(transform: (DeviceCameraSettings) -> DeviceCameraSettings) = settings.update(transform)

        override suspend fun newPassword() = settings.update { it.copy(credentials = it.credentials.copy(password = "another-password")) }

        override suspend fun picture(): ByteArray? = null
        override suspend fun offerPictures(take: suspend () -> ByteArray?): Nothing = awaitCancellation()
        override fun report(status: DeviceCameraStatus) {
            this.status.value = status
        }
    }

    /** Counts the saves: each one is an edit that sync sends to every paired device. */
    private class Cameras(private val all: FakeCameraRepository = FakeCameraRepository()) : io.github.tiper.vigil.domain.repository.CameraRepository by all {
        var saves = 0
        var canSave = true
        val list: List<Camera> get() = all.cameras.value

        override suspend fun save(camera: Camera) {
            check(canSave) { "keystore unavailable" }
            saves++
            all.save(camera)
        }
    }

    private val device = FakeDeviceCamera()
    private val cameras = Cameras()
    private val announce = AnnounceDeviceCameraUseCase(device, cameras)

    @Test
    fun aNewPasswordIsLongAndPlain() {
        var seed = 0
        val password = newDeviceCameraPassword { count -> ByteArray(count) { (seed++ * 37).toByte() } }
        assertEquals(16, password.length)
        assertTrue(password.all { it in 'a'..'z' || it in '2'..'9' }, password)
        assertFalse(password.any { it in "lo01" }, password)
        assertNotEquals(password, newDeviceCameraPassword { count -> ByteArray(count) { (seed++ * 37).toByte() } })
        assertTrue(isValidDeviceCameraSignIn(Credentials("vigil", password)))
    }

    @Test
    fun aSignInNeedsANameAndARealPassword() = runTest {
        assertFalse(isValidDeviceCameraSignIn(Credentials("", "long-enough")))
        assertFalse(isValidDeviceCameraSignIn(Credentials("me:you", "long-enough")))
        assertFalse(isValidDeviceCameraSignIn(Credentials("me", "short")))
        assertFalse(isValidDeviceCameraSignIn(Credentials("me", "with a space")))

        val update = UpdateDeviceCameraUseCase(device)
        assertFalse(update.signIn(Credentials("me", "short")))
        assertEquals("first-password", device.settings.value.credentials.password)
        assertTrue(update.signIn(Credentials("me", "long-enough")))
        assertEquals(Credentials("me", "long-enough"), device.settings.value.credentials)
    }

    @Test
    fun turningItOffForgetsWhatInterruptedIt() = runTest {
        val paused = DeviceCameraInterruption(DeviceCameraInterruption.Kind.Paused, Instant.fromEpochSeconds(1_700_000_000))
        val update = UpdateDeviceCameraUseCase(device)
        update { it.copy(enabled = true, interruption = paused) }
        assertEquals(paused, device.settings.value.interruption)
        update { it.copy(enabled = false) }
        update { it.copy(enabled = true) }
        assertNull(device.settings.value.interruption)
    }

    @Test
    fun theAddressIsWhereTheStreamIs() {
        assertEquals("rtsp://192.168.1.20:8554/camera", deviceCameraAddress("192.168.1.20"))
    }

    @Test
    fun theSmallerStreamIsBesideIt() {
        assertEquals("rtsp://192.168.1.20:8555/camera", deviceCameraPreviewAddress("192.168.1.20"))
    }

    @Test
    fun theDeviceJoinsTheCamerasWithItsSignIn() = runTest {
        announce("rtsp://192.168.1.20:8554/camera", "rtsp://192.168.1.20:8555/camera", "Old phone")

        val camera = cameras.list.single()
        assertEquals(CameraId("this-phone"), camera.id)
        assertEquals("Old phone", camera.name)
        assertEquals(StreamSource.Rtsp("rtsp://192.168.1.20:8554/camera"), camera.source)
        // Grids elsewhere show this phone small, without being told to by hand.
        assertEquals(StreamSource.Rtsp("rtsp://192.168.1.20:8555/camera"), camera.preview)
        assertEquals(Credentials("vigil", "first-password"), camera.credentials)
    }

    @Test
    fun announcingTheSameAgainChangesNothing() = runTest {
        announce("rtsp://192.168.1.20:8554/camera", "rtsp://192.168.1.20:8555/camera", "Old phone")
        announce("rtsp://192.168.1.20:8554/camera", "rtsp://192.168.1.20:8555/camera", "Old phone")
        assertEquals(1, cameras.saves)
    }

    @Test
    fun aNewAddressOrPasswordKeepsWhatWasSetUp() = runTest {
        announce("rtsp://192.168.1.20:8554/camera", "rtsp://192.168.1.20:8555/camera", "Old phone")
        cameras.save(cameras.list.single().copy(name = "Hallway", group = "Inside"))

        announce("rtsp://10.0.0.7:8554/camera", "rtsp://10.0.0.7:8555/camera", "Old phone")
        device.newPassword()
        announce("rtsp://10.0.0.7:8554/camera", "rtsp://10.0.0.7:8555/camera", "Old phone")

        val camera = cameras.list.single()
        assertEquals("Hallway", camera.name)
        assertEquals("Inside", camera.group)
        assertEquals("rtsp://10.0.0.7:8554/camera", camera.source.url)
        assertEquals("another-password", camera.credentials?.password)
    }

    @Test
    fun aRemovalOrOldCopyFromAnotherDeviceIsPutRight() = runTest {
        backgroundScope.launch { announce.keep(flowOf("192.168.1.20"), "Old phone") }
        runCurrent()
        val announced = cameras.list.single()

        // What a device that held it before pairing sends: its removal, then a copy from before ONVIF.
        cameras.delete(CameraId("this-phone"))
        runCurrent()
        assertEquals(announced, cameras.list.single())

        cameras.save(announced.copy(credentials = Credentials("vigil", "old-password"), onvif = null))
        runCurrent()
        assertEquals(announced, cameras.list.single())
    }

    @Test
    fun aSignInThatCantBeSavedDoesntStopTheNextOne() = runTest {
        cameras.canSave = false
        backgroundScope.launch { announce.keep(flowOf("192.168.1.20"), "Old phone") }
        runCurrent()
        cameras.canSave = true
        device.newPassword()
        runCurrent()
        assertEquals("another-password", cameras.list.single().credentials?.password)
    }

    @Test
    fun withdrawingTakesTheDeviceOutOfTheCameras() = runTest {
        cameras.save(Camera(CameraId("other"), "Door", StreamSource.Rtsp("rtsp://192.168.1.9/live")))
        announce.withdraw()
        assertEquals(1, cameras.list.size)

        announce("rtsp://192.168.1.20:8554/camera", "rtsp://192.168.1.20:8555/camera", "Old phone")
        announce.withdraw()
        assertEquals(listOf(CameraId("other")), cameras.list.map { it.id })
    }

    @Test
    fun aLensOffersTheUsualSizesAtTheRatesItKeepsUp() {
        // The Galaxy S6's front camera, as far as it records, and its limits.
        val sizes = listOf(1920 to 1080, 1440 to 1080, 1280 to 720, 1056 to 864, 960 to 720, 720 to 480, 640 to 480, 320 to 240)
        val modes = deviceCameraModes(sizes) { _, height, rate -> rate <= 30 && (height <= 720 || rate <= 15) }
        assertEquals(
            listOf(
                DeviceCameraMode(1920, 1080, 15),
                DeviceCameraMode(1920, 1080, 10),
                DeviceCameraMode(1280, 720, 30),
                DeviceCameraMode(1280, 720, 15),
                DeviceCameraMode(1280, 720, 10),
                DeviceCameraMode(720, 480, 30),
                DeviceCameraMode(720, 480, 15),
                DeviceCameraMode(720, 480, 10),
            ),
            modes,
        )
        // None of the usual sizes: the biggest it has.
        assertEquals(listOf(DeviceCameraMode(800, 600, 10)), deviceCameraModes(listOf(800 to 600)) { _, _, rate -> rate == 10 })
    }

    @Test
    fun theModeIsTheOneAskedForOrTheNearestBelow() {
        val modes = listOf(
            DeviceCameraMode(1920, 1080, 30),
            DeviceCameraMode(1920, 1080, 15),
            DeviceCameraMode(1280, 720, 60),
            DeviceCameraMode(640, 480, 30),
        )
        assertEquals(DeviceCameraMode(1920, 1080, 15), chooseMode(modes, DeviceCameraMode(1920, 1080, 15)))
        // 4K at 60 on a lens that has neither: the biggest it has, as fast as it goes.
        assertEquals(DeviceCameraMode(1920, 1080, 30), chooseMode(modes, DeviceCameraMode(3840, 2160, 60)))
        // Fewer a second than any it has at that size: the fewest.
        assertEquals(DeviceCameraMode(1280, 720, 60), chooseMode(modes, DeviceCameraMode(1280, 720, 15)))
        // Smaller than any: the smallest.
        assertEquals(DeviceCameraMode(640, 480, 30), chooseMode(modes, DeviceCameraMode(320, 240, 15)))
        assertEquals(null, chooseMode(emptyList(), DeviceCameraMode.Default))
    }

    @Test
    fun theFrameRateTopsOutAtWhatWasAskedWithRoomForDarkRooms() {
        val ranges = listOf(15 to 15, 7 to 15, 24 to 24, 15 to 30, 30 to 30)
        assertEquals(7 to 15, chooseFrameRateRange(ranges, 15))
        assertEquals(15 to 30, chooseFrameRateRange(ranges, 30))
        // Nothing stops at 10: the least over it.
        assertEquals(7 to 15, chooseFrameRateRange(ranges, 10))
        assertEquals(15 to 24, chooseFrameRateRange(listOf(15 to 24, 24 to 24), 30))
        assertEquals(null, chooseFrameRateRange(emptyList(), 30))
    }

    @Test
    fun moreAndBiggerPicturesTakeMoreData() {
        assertEquals(800_000, deviceCameraBitRate(640, 480, 15))
        assertTrue(deviceCameraBitRate(640, 480, 30) > deviceCameraBitRate(640, 480, 15))
        val hd = deviceCameraBitRate(1280, 720, 15)
        val fullHd = deviceCameraBitRate(1920, 1080, 15)
        val uhd = deviceCameraBitRate(3840, 2160, 15)
        assertTrue(hd in 1_500_000..2_500_000, "$hd")
        assertTrue(fullHd in 3_000_000..4_500_000, "$fullHd")
        assertTrue(uhd in 8_000_000..12_000_000, "$uhd")
    }

    @Test
    fun inTheDarkTheFrameRateGoesAsSlowAsTheCameraCan() {
        // What a Redmi 7A and a Galaxy S6 offer.
        val redmi = listOf(15 to 15, 7 to 20, 20 to 20, 7 to 24, 24 to 24, 7 to 30)
        assertEquals(7 to 20, chooseNightFrameRateRange(redmi, 15, 15 to 15))
        assertEquals(null, chooseNightFrameRateRange(redmi, 30, 7 to 30))
        val s6 = listOf(15 to 15, 24 to 24, 10 to 30, 15 to 30, 30 to 30)
        assertEquals(10 to 30, chooseNightFrameRateRange(s6, 15, 15 to 15))
        assertEquals(10 to 30, chooseNightFrameRateRange(s6, 10, 15 to 15))
        // Nothing slower than the day's: no change at night.
        assertEquals(null, chooseNightFrameRateRange(s6, 30, 10 to 30))
        assertEquals(null, chooseNightFrameRateRange(listOf(15 to 15), 15, 15 to 15))
        // Below what was asked, when that's all there is.
        assertEquals(5 to 10, chooseNightFrameRateRange(listOf(15 to 15, 5 to 10), 15, 15 to 15))
    }

    @Test
    fun nightComesWhenPicturesNeedLongExposuresOrHighIso() {
        val frame = 66_666_666L
        // As a Redmi 7A did in a dim room: half a frame, at high ISO.
        val redmi = NightWatch(dayFrameRate = 15, cleanIso = 800)
        assertFalse(redmi.see(frame / 2, 2329, 0))
        assertTrue(redmi.see(frame / 2, 2329, 2_000))
        // As a Galaxy S6 did in a lit room: a whole frame, at the lowest ISO. That's not dark.
        val s6 = NightWatch(dayFrameRate = 15, cleanIso = 1200)
        assertFalse(s6.see(frame, 50, 0))
        assertFalse(s6.see(frame, 50, 10_000))
    }

    @Test
    fun nightNeedsAWhileToComeAndGo() {
        val watch = NightWatch(dayFrameRate = 15, cleanIso = 800)
        val frame = 66_666_666L
        assertFalse(watch.see(frame, 400, 0))
        assertFalse(watch.see(frame, 800, 100))
        assertFalse(watch.see(frame, 800, 2_000))
        // A moment of light starts the count again.
        assertFalse(watch.see(frame / 10, 100, 2_050))
        assertFalse(watch.see(frame, 800, 2_100))
        assertFalse(watch.see(frame, 800, 4_000))
        assertTrue(watch.see(frame, 800, 4_100))
        // At night pictures may take longer and amplify less: the same light, still night.
        assertTrue(watch.see(frame * 3, 270, 5_000))
        // Brighter, but not by much: still night.
        assertTrue(watch.see(frame, 450, 6_000))
        assertTrue(watch.see(frame, 450, 9_000))
        // Lights on, for long enough.
        assertTrue(watch.see(frame / 4, 400, 10_000))
        assertTrue(watch.see(frame / 4, 400, 11_000))
        assertFalse(watch.see(frame / 4, 400, 12_000))
        assertFalse(watch.night)
    }

    @Test
    fun indoorDaylightIsDayForTheRedmi7A() {
        val ms = 1_000_000L
        // Its sensor amplifies up to 1600 itself. Lamp-lit at night it took 33 ms at ISO 3420; by day, about 700.
        val watch = NightWatch(dayFrameRate = 30, cleanIso = 1600)
        assertFalse(watch.see(33 * ms, 700, 0))
        assertFalse(watch.see(33 * ms, 700, 5_000))
        assertFalse(watch.see(33 * ms, 3420, 6_000))
        assertTrue(watch.see(33 * ms, 3420, 8_000))
        // Morning at night's longer pictures: 71 ms at ISO 326 is day again.
        assertTrue(watch.see(71 * ms, 326, 9_000))
        assertFalse(watch.see(71 * ms, 326, 11_000))
    }

    @Test
    fun aCameraThatRestartsAtNightStartsAtNight() {
        val frame = 66_666_666L
        val watch = NightWatch(dayFrameRate = 15, cleanIso = 800, night = true)
        assertTrue(watch.night)
        // Still dark: it stays.
        assertTrue(watch.see(frame, 800, 0))
        assertTrue(watch.see(frame, 800, 3_000))
    }

    @Test
    fun inTheDarkPicturesGatherLightForOnlyAsLongAsTheSensorsOwnGainNeeds() {
        val ms = 1_000_000L
        val long = LongExposure(times = 10_000L..456 * ms, isos = 100..1600, longest = 100 * ms, frame = 33 * ms)
        // What the Redmi 7A chose in a lamp-lit room: 33 ms at ISO 3420, past the 1600 its sensor amplifies itself.
        assertEquals(Exposure(70_537_500, 1600), long.start(Exposure(33 * ms, 3420)))
        // Darker still: no longer than ten a second, amplified for the rest.
        assertEquals(Exposure(100 * ms, 1600), long.start(Exposure(400 * ms, 3200)))
        // Within a frame it costs nothing to gather the light at the least gain.
        assertEquals(Exposure(33 * ms, 151), long.start(Exposure(10 * ms, 500)))
        assertEquals(Exposure(20 * ms, 100), long.start(Exposure(10 * ms, 200)))
    }

    @Test
    fun longExposuresFollowHowBrightThePicturesCome() {
        val ms = 1_000_000L
        val long = LongExposure(times = 10_000L..456 * ms, isos = 100..1600, longest = 100 * ms, frame = 33 * ms)
        val now = Exposure(100 * ms, 800)
        assertEquals(now, long.adjust(now, 95.0))
        // Too dark: more light, at most twice as much a step.
        assertEquals(Exposure(100 * ms, 1600), long.adjust(now, 20.0))
        assertEquals(Exposure(100 * ms, 1600), long.adjust(now, 0.0))
        // Too bright: half, which the sensor's own gain gathers in less time.
        assertEquals(Exposure(33 * ms, 1212), long.adjust(now, 250.0))
    }

    @Test
    fun nightAndDayComeByThemselvesWithLongExposures() {
        // The Redmi 7A at 30 a second: what its camera chose by day, and the sensor's limits.
        val ms = 1_000_000L
        val watch = NightWatch(dayFrameRate = 30, cleanIso = 800)
        val long = LongExposure(times = 10_000L..456 * ms, isos = 100..1600, longest = 100 * ms)
        // A room in which [light] (nanoseconds times ISO) makes pictures this bright, from 0 to 255.
        fun brightness(light: Double, room: Double) = (light * room).coerceAtMost(255.0)
        val lit = 100 / (9.0 * ms * 336) // The camera's own exposure in a lit room makes it 100.
        val dark = lit / 40

        var time = 0L
        var exposure: Exposure? = null
        var chosen = Exposure(9 * ms, 336)
        var metered = 0L
        fun live(room: Double, seconds: Int) {
            repeat(seconds * 10) {
                time += 100
                val now = exposure
                if (now == null) {
                    // The camera's own exposure: as much as it takes, 33 ms at most, amplified for the rest.
                    val light = 100 / room
                    chosen = Exposure(minOf(33 * ms, (light / 100).toLong()), (light / minOf(33 * ms, (light / 100).toLong())).toInt())
                    watch.see(chosen.time, chosen.iso, time)
                    if (watch.night) exposure = long.start(chosen)
                } else {
                    watch.see(now.time, now.iso, time)
                    if (time - metered >= 1_000) {
                        metered = time
                        exposure = long.adjust(now, brightness(now.light, room))
                    }
                    if (!watch.night) exposure = null
                }
            }
        }

        live(lit, 10)
        assertFalse(watch.night)
        live(dark, 10)
        assertTrue(watch.night)
        // Lights on: the long exposure shrinks to what the room needs, and that's day.
        live(lit, 15)
        assertFalse(watch.night)
        live(dark, 10)
        assertTrue(watch.night)
    }

    @Test
    fun aCamerasParametersSayWhatAViewerCanChange() {
        assertEquals(CameraControls.None, DeviceCameraParameters.controls(emptyMap()))
        assertEquals(
            CameraControls(light = true, lens = DeviceCameraLens.Front),
            DeviceCameraParameters.controls(mapOf("light" to "on", "lens" to "front")),
        )
        // A front lens with no light by it.
        assertEquals(CameraControls(lens = DeviceCameraLens.Front), DeviceCameraParameters.controls(mapOf("lens" to "front")))
        assertEquals(CameraControls.None, DeviceCameraParameters.controls(mapOf("light" to "dim", "lens" to "side")))
        assertEquals(DeviceCameraParameters.lensValues, DeviceCameraLens.entries.map(DeviceCameraParameters::lens).toSet())
        val modes = listOf(DeviceCameraMode(1920, 1080, 30), DeviceCameraMode(1280, 720, 60))
        assertEquals(
            CameraControls(mode = DeviceCameraMode(1920, 1080, 30), modes = modes),
            DeviceCameraParameters.controls(mapOf("mode" to "1920x1080@30", "modes" to DeviceCameraParameters.modes(modes))),
        )
        assertEquals(CameraControls.None, DeviceCameraParameters.controls(mapOf("mode" to "big")))
    }

    private val wide = DeviceCameraMode(1920, 1080, 30)
    private val small30 = DeviceCameraMode(864, 480, 30)
    private val small15 = DeviceCameraMode(864, 480, 15)
    private val small10 = DeviceCameraMode(864, 480, 10)

    @Test
    fun anEncoderStandingInIsSparedBigAndFastPictures() {
        assertEquals(listOf(small15, small10), modesForStandIn(listOf(wide, small30, small15, small10)))
    }

    @Test
    fun aCameraWithOnlyBigPicturesGivesItsSmallest() {
        val medium = DeviceCameraMode(1280, 720, 30)
        assertEquals(listOf(medium), modesForStandIn(listOf(wide, medium)))
        assertEquals(emptyList(), modesForStandIn(emptyList()))
    }
}
