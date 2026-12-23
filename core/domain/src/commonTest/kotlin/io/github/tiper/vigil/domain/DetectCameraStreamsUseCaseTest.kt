package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.DetectedStream
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.OnvifDevice
import io.github.tiper.vigil.domain.model.OnvifProfile
import io.github.tiper.vigil.domain.model.OnvifUnauthorizedException
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.domain.model.RtspProbeResult
import io.github.tiper.vigil.domain.model.SoundSensitivity
import io.github.tiper.vigil.domain.model.StreamDetection
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.repository.OnvifRepository
import io.github.tiper.vigil.domain.repository.RtspProbeRepository
import io.github.tiper.vigil.domain.usecase.DetectCameraStreamsUseCase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest

class DetectCameraStreamsUseCaseTest {
    private val admin = Credentials("admin", "secret")

    @Test
    fun prefersSnapshotsWhereRtspCannotPlay() = runTest {
        val onvif = FakeOnvif { url ->
            if (":80/" !in url) throw Exception("Connection refused")
            OnvifDevice(
                url, "Acme", "X1",
                listOf(
                    OnvifProfile("main", "Main", 1920, 1080, "rtsp://10.0.0.5/main", "http://10.0.0.5/snap.jpg", true),
                    OnvifProfile("sub", "Sub", 640, 360, "rtsp://10.0.0.5/sub", null, false),
                ),
            )
        }
        val rtsp = FakeRtsp(isSupported = false, isPlayable = false) { error("not probed") }
        val found = DetectCameraStreamsUseCase(onvif, rtsp)("10.0.0.5", null, admin) as StreamDetection.Found
        assertEquals(listOf("http://10.0.0.5/snap.jpg", "rtsp://10.0.0.5/sub"), found.streams.map { it.source.url })
    }

    @Test
    fun usesOnvifProfilesBiggestFirst() = runTest {
        val onvif = FakeOnvif { url ->
            if (":8000/" !in url) throw Exception("Connection refused")
            OnvifDevice(
                url, "Acme", "X1",
                listOf(
                    OnvifProfile("sub", "Sub", 640, 360, "rtsp://10.0.0.5/sub", null, false),
                    OnvifProfile("main", "Main", 1920, 1080, "rtsp://10.0.0.5/main", null, true),
                ),
            )
        }
        val detection = DetectCameraStreamsUseCase(onvif, FakeRtsp { error("not probed") })("10.0.0.5", null, admin)

        val found = detection as StreamDetection.Found
        assertEquals(listOf("rtsp://10.0.0.5/main", "rtsp://10.0.0.5/sub"), found.streams.map { it.source.url })
        assertEquals(listOf(false, true), found.streams.map { it.isSubStream })
        assertEquals(OnvifBinding("http://10.0.0.5:8000/onvif/device_service", "main", true), found.streams[0].onvif)
    }

    @Test
    fun aPastedAddressSignsInAndTriesItsOwnPathFirst() = runTest {
        val probed = mutableListOf<Pair<String, Credentials?>>()
        val rtsp = FakeRtsp { url ->
            if (url.endsWith("/Streaming/Channels/101")) RtspProbeResult.Video("H264", 1280, 720) else RtspProbeResult.NotFound
        }
        val recording = object : RtspProbeRepository by rtsp {
            override suspend fun probe(url: String, credentials: Credentials?) = rtsp.probe(url, credentials).also { probed += url to credentials }
        }
        val detection = DetectCameraStreamsUseCase(FakeOnvif { throw Exception("No ONVIF") }, recording)(
            "rtsp://admin:p%40ss.@192.168.1.104:554/Streaming/Channels/101", null, Credentials("", ""),
        )

        assertEquals(listOf("rtsp://192.168.1.104:554/Streaming/Channels/101"), (detection as StreamDetection.Found).streams.map { it.source.url })
        assertEquals("rtsp://192.168.1.104:554/Streaming/Channels/101" to Credentials("admin", "p@ss."), probed.first())
    }

    @Test
    fun aSecureAddressIsOnlyAskedOverOnvifOnHttps() = runTest {
        val asked = mutableListOf<String>()
        val onvif = FakeOnvif { url -> asked += url; throw Exception("No ONVIF") }

        DetectCameraStreamsUseCase(onvif, FakeRtsp { RtspProbeResult.NotFound })(
            "rtsps://192.0.2.5:7441/live", null, admin, deviceService = "http://192.0.2.5:8000/onvif/device_service",
        )

        assertEquals(listOf("https://192.0.2.5:7441/onvif/device_service", "https://192.0.2.5:443/onvif/device_service"), asked)
    }

    @Test
    fun aSecureAddressIsOnlyGuessedOverRtsps() = runTest {
        val probed = mutableListOf<String>()
        val rtsp = FakeRtsp { url -> probed += url; if (url.endsWith("/stream1")) RtspProbeResult.Video("H264", 1280, 720) else RtspProbeResult.NotFound }

        val detection = DetectCameraStreamsUseCase(FakeOnvif { throw Exception("No ONVIF") }, rtsp)("rtsps://192.0.2.5/live", null, admin)

        assertEquals("rtsps://192.0.2.5:322/stream1", (detection as StreamDetection.Found).streams.first().source.url)
        assertEquals(listOf("rtsps://"), probed.map { it.substringBefore("192.0.2.5") }.distinct())
    }

    @Test
    fun aCertificateThisDeviceDoesNotTrustEndsTheSearch() = runTest {
        var probes = 0
        val rtsp = FakeRtsp { probes++; RtspProbeResult.Unreachable("untrusted", FeedFailure.Untrusted) }

        val detection = DetectCameraStreamsUseCase(FakeOnvif { throw Exception("No ONVIF") }, rtsp)("rtsps://192.0.2.5:7441/live", null, admin)

        assertEquals(StreamDetection.Unreachable("untrusted", FeedFailure.Untrusted), detection)
        assertEquals(1, probes)
    }

    @Test
    fun aSecureCameraOfAKnownModelIsTriedOverRtsps() = runTest {
        val onvif = FakeOnvif { url -> if (url.startsWith("https://")) OnvifDevice(url, "Hikvision", "DS-2CD2043G2", emptyList()) else error("plain") }
        val probed = mutableListOf<String>()
        val rtsp = FakeRtsp { url -> probed += url; RtspProbeResult.NotFound }

        DetectCameraStreamsUseCase(onvif, rtsp)("https://192.0.2.5", null, admin)

        assertEquals(listOf("rtsps://"), probed.map { it.substringBefore("192.0.2.5") }.distinct())
    }

    @Test
    fun probesBrandPathsWhenOnvifIsMissing() = runTest {
        val probed = mutableListOf<String>()
        val rtsp = FakeRtsp { url ->
            probed += url
            when (url.substringAfter("554")) {
                "/unicast/c1/s0/live" -> RtspProbeResult.Video("H264", 2560, 1440)
                "/unicast/c1/s1/live" -> RtspProbeResult.Video("H264", 640, 480)
                else -> RtspProbeResult.NotFound
            }
        }
        val detection = DetectCameraStreamsUseCase(FakeOnvif { throw Exception("No ONVIF") }, rtsp)("10.0.0.5", null, admin)

        assertEquals(
            StreamDetection.Found(
                listOf(
                    DetectedStream(StreamSource.Rtsp("rtsp://10.0.0.5:554/unicast/c1/s0/live"), "Uniview", width = 2560, height = 1440),
                    DetectedStream(StreamSource.Rtsp("rtsp://10.0.0.5:554/unicast/c1/s1/live"), "Uniview", isSubStream = true, width = 640, height = 480),
                ),
            ),
            detection,
        )
        assertEquals("rtsp://10.0.0.5:554/vigil-probe", probed.first())
    }

    @Test
    fun stopsAtTheFirstRefusalSoTheAccountIsNotLocked() = runTest {
        var probes = 0
        val rtsp = FakeRtsp { probes++; RtspProbeResult.Unauthorized }

        val detection = DetectCameraStreamsUseCase(FakeOnvif { throw Exception("No ONVIF") }, rtsp)("10.0.0.5", null, admin)

        assertEquals(StreamDetection.WrongCredentials, detection)
        assertEquals(1, probes)
    }

    @Test
    fun cameraThatServesAnyPathUsesTheRoot() = runTest {
        val rtsp = FakeRtsp { RtspProbeResult.Video("H264", 1280, 720) }

        val detection = DetectCameraStreamsUseCase(FakeOnvif { throw Exception("No ONVIF") }, rtsp)("10.0.0.5:8654", null, null)

        assertEquals(listOf("rtsp://10.0.0.5:8654/"), (detection as StreamDetection.Found).streams.map { it.source.url })
    }

    @Test
    fun reportsUnplayableCodecs() = runTest {
        val rtsp = FakeRtsp { url -> if (url.endsWith("/stream1")) RtspProbeResult.Video("JPEG", null, null) else RtspProbeResult.NotFound }

        val detection = DetectCameraStreamsUseCase(FakeOnvif { throw Exception("No ONVIF") }, rtsp)("10.0.0.5", null, admin)

        assertEquals(StreamDetection.UnsupportedCodec("JPEG"), detection)
    }

    @Test
    fun acceptsH265() = runTest {
        val rtsp = FakeRtsp { url -> if (url.endsWith("/stream1")) RtspProbeResult.Video("H265", 2560, 1440) else RtspProbeResult.NotFound }

        val detection = DetectCameraStreamsUseCase(FakeOnvif { throw Exception("No ONVIF") }, rtsp)("10.0.0.5", null, admin)

        assertEquals("rtsp://10.0.0.5:554/stream1", (detection as StreamDetection.Found).streams.first().source.url)
    }

    @Test
    fun onvifRefusalIsWrongCredentialsWhereRtspCantBeProbed() = runTest {
        val rtsp = FakeRtsp(isSupported = false) { error("not probed") }

        val detection = DetectCameraStreamsUseCase(FakeOnvif { throw OnvifUnauthorizedException() }, rtsp)("10.0.0.5", null, admin)

        assertEquals(StreamDetection.WrongCredentials, detection)
    }

    @Test
    fun aPortThatRefusesSaysMoreThanOnesThatStaySilent() = runTest {
        val rtsp = FakeRtsp { url ->
            if (":8554/" in url) RtspProbeResult.Unreachable("refused", FeedFailure.Refused, "10.0.0.x") else RtspProbeResult.Unreachable("no answer")
        }

        val detection = DetectCameraStreamsUseCase(FakeOnvif { throw Exception("No ONVIF") }, rtsp)("10.0.0.5", null, admin)

        assertEquals(StreamDetection.Unreachable("refused", FeedFailure.Refused, "10.0.0.x"), detection)
    }

    @Test
    fun aNameNobodyKnowsIsNotTriedOnEveryPort() = runTest {
        var probes = 0
        val rtsp = FakeRtsp { probes++; RtspProbeResult.Unreachable("no such host", FeedFailure.UnknownHost) }

        val detection = DetectCameraStreamsUseCase(FakeOnvif { throw Exception("No ONVIF") }, rtsp)("camera.invalid", null, admin)

        assertEquals(StreamDetection.Unreachable("no such host", FeedFailure.UnknownHost), detection)
        assertEquals(1, probes)
    }

    private class FakeRtsp(
        override val isSupported: Boolean = true,
        override val isPlayable: Boolean = true,
        private val answer: (String) -> RtspProbeResult,
    ) : RtspProbeRepository {
        override suspend fun probe(url: String, credentials: Credentials?) = answer(url)
    }

    internal class FakeOnvif(private val answer: (String) -> OnvifDevice) : OnvifRepository {
        var discovered: List<DiscoveredDevice> = emptyList()
        override val isDiscoverySupported = false
        override suspend fun discover(timeout: Duration): List<DiscoveredDevice> = discovered
        override suspend fun inspect(deviceServiceUrl: String, credentials: Credentials?) = answer(deviceServiceUrl)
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
        override suspend fun snapshot(binding: OnvifBinding, credentials: Credentials?): ByteArray? = null
    }
}
