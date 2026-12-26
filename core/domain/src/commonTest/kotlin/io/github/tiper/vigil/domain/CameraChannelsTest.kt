package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.OnvifDevice
import io.github.tiper.vigil.domain.model.OnvifProfile
import io.github.tiper.vigil.domain.model.RtspProbeResult
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.byChannel
import io.github.tiper.vigil.domain.model.streams
import io.github.tiper.vigil.domain.repository.CameraRepository
import io.github.tiper.vigil.domain.repository.RtspProbeRepository
import io.github.tiper.vigil.domain.usecase.AddCameraChannelsUseCase
import io.github.tiper.vigil.domain.usecase.SaveCameraUseCase
import io.github.tiper.vigil.domain.usecase.SaveCameraUseCase.ValidationError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlinx.coroutines.test.runTest

class CameraChannelsTest {
    private val nvr = OnvifDevice(
        "http://10.0.0.9/onvif/device_service", "Acme", "NVR-4",
        listOf(
            profile("ch1-sub", "VideoSource_1", 640, 360),
            profile("ch1-main", "VideoSource_1", 2560, 1440),
            profile("ch2-main", "VideoSource_2", 1920, 1080),
            profile("ch2-sub", "VideoSource_2", 640, 360),
        ),
    )

    @Test
    fun recordersHaveAChannelPerVideoSource() {
        val channels = nvr.streams(playsRtsp = true).byChannel()

        assertEquals(listOf(listOf("ch1-main", "ch1-sub"), listOf("ch2-main", "ch2-sub")), channels.map { c -> c.map { it.name } })
        assertEquals(listOf(listOf(false, true), listOf(false, true)), channels.map { c -> c.map { it.isSubStream } })
    }

    @Test
    fun aCameraIsOneChannel() {
        val camera = nvr.copy(profiles = nvr.profiles.filter { it.videoSource == "VideoSource_1" })

        val streams = camera.streams(playsRtsp = true)

        assertEquals(listOf(null, null), streams.map { it.channel })
        assertEquals(1, streams.byChannel().size)
    }

    @Test
    fun aProfileVigilCannotPlayIsNotOfferedBesideOneItCan() {
        // As Axis lists them: a Motion JPEG profile of the same size, ahead of the H.264 one.
        val jpeg = profile("jpeg", "VideoSource_1", 1920, 1080).copy(encoding = "JPEG", snapshotUrl = "http://10.0.0.9/still.jpg")
        val h264 = profile("h264", "VideoSource_1", 1920, 1080).copy(encoding = "H264")
        val h265 = profile("h265", "VideoSource_1", 640, 360).copy(encoding = "H265")

        assertEquals(listOf("h264", "h265"), nvr.copy(profiles = listOf(jpeg, h264, h265)).streams(playsRtsp = true).map { it.name })
        // On its own, its stills are better than nothing.
        assertEquals(listOf<StreamSource>(StreamSource.Snapshot("http://10.0.0.9/still.jpg")), nvr.copy(profiles = listOf(jpeg)).streams(playsRtsp = true).map { it.source })
        assertEquals(emptyList(), nvr.copy(profiles = listOf(jpeg.copy(snapshotUrl = null))).streams(playsRtsp = true))
        // Another channel's video is no reason to leave a channel out.
        val other = jpeg.copy(videoSource = "VideoSource_2")
        assertEquals(listOf("h264", "jpeg"), nvr.copy(profiles = listOf(h264, other)).streams(playsRtsp = true).map { it.name })
    }

    @Test
    fun savesEveryChannelAsACamera() = runTest {
        val repository = FakeCameraRepository()
        val add = AddCameraChannelsUseCase(SaveCameraUseCase(repository), Rtsp)

        assertEquals(emptySet(), add(" Garage NVR ", nvr, Credentials("admin", "secret")))

        val cameras = repository.cameras.value
        assertEquals(listOf("Garage NVR 1", "Garage NVR 2"), cameras.map { it.name })
        assertEquals(listOf("rtsp://10.0.0.9/ch1-main", "rtsp://10.0.0.9/ch2-main"), cameras.map { it.source.url })
        assertEquals(listOf("rtsp://10.0.0.9/ch1-sub", "rtsp://10.0.0.9/ch2-sub"), cameras.map { it.preview?.url })
        assertEquals(listOf("Garage NVR", "Garage NVR"), cameras.map { it.group })
        assertEquals(listOf("ch1-main", "ch2-main"), cameras.map { it.onvif?.profileToken })
    }

    @Test
    fun onlyAStreamFitForGridsIsSavedForThem() = runTest {
        val repository = FakeCameraRepository()
        val streams = nvr.streams(playsRtsp = true).map { if (it.name == "ch1-sub") it.copy(isSubStream = false) else it }

        AddCameraChannelsUseCase(SaveCameraUseCase(repository), Rtsp)("Garage NVR", streams, null)

        assertEquals(listOf(null, "rtsp://10.0.0.9/ch2-sub"), repository.cameras.value.map { it.preview?.url })
    }

    @Test
    fun aFailureLeavesNoChannelBehindToBeAddedTwice() = runTest {
        val repository = FakeCameraRepository()
        val full = object : CameraRepository by repository {
            override suspend fun saveAll(cameras: List<Camera>) = error("Disk full")
        }
        assertFails { AddCameraChannelsUseCase(SaveCameraUseCase(full), Rtsp)("Garage NVR", nvr, null) }
        assertEquals(emptyList(), repository.cameras.value)
    }

    @Test
    fun needsAName() = runTest {
        val repository = FakeCameraRepository()
        assertEquals(setOf(ValidationError.BlankName), AddCameraChannelsUseCase(SaveCameraUseCase(repository), Rtsp)(" ", nvr, null))
        assertEquals(emptyList(), repository.cameras.value)
    }

    private fun profile(token: String, source: String, width: Int, height: Int) =
        OnvifProfile(token, token, width, height, "rtsp://10.0.0.9/$token", null, supportsPtz = false, videoSource = source)

    private object Rtsp : RtspProbeRepository {
        override val isSupported = true
        override val isPlayable = true
        override suspend fun probe(url: String, credentials: Credentials?): RtspProbeResult = RtspProbeResult.NotFound
    }
}
