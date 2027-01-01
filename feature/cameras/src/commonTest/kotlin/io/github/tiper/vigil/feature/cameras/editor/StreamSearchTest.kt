package io.github.tiper.vigil.feature.cameras.editor

import io.github.tiper.vigil.domain.model.CameraModel
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.domain.model.OnvifDevice
import io.github.tiper.vigil.domain.model.OnvifProfile
import io.github.tiper.vigil.domain.model.RtspProbeResult
import io.github.tiper.vigil.domain.model.StreamDetection
import io.github.tiper.vigil.domain.model.StreamPaths
import io.github.tiper.vigil.domain.model.StreamTrial
import io.github.tiper.vigil.domain.model.hostAndPort
import io.github.tiper.vigil.domain.repository.RtspProbeRepository
import io.github.tiper.vigil.domain.usecase.DetectCameraStreamsUseCase
import io.github.tiper.vigil.testing.FakeOnvif
import io.github.tiper.vigil.testing.FakeRtspProbe
import io.github.tiper.vigil.testing.InMemoryLearnedPaths
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class StreamSearchTest {
    private val onvif = FakeOnvif()
    private var rtsp: RtspProbeRepository = FakeRtspProbe()
    private val learned = InMemoryLearnedPaths()
    private val state = MutableStateFlow(CameraEditorUiState())

    /** A search for the camera at [address], running at once as the editor's do. */
    private fun TestScope.search(address: String = "192.168.1.20", found: DiscoveredDevice? = null): StreamSearch {
        state.update { it.copy(form = it.form.copy(address = address)) }
        val scope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
        return StreamSearch(scope, state, state::update, DetectCameraStreamsUseCase(onvif, rtsp, learned), found)
    }

    private fun TestScope.foundCamera(): StreamSearch {
        onvif.device = dome
        return search().also {
            it.detect()
            advanceUntilIdle()
        }
    }

    private val found get() = (state.value.detection as StreamDetection.Found).streams

    @Test
    fun anotherAddressTypedOverAFoundCamerasIsTheOnlyOneAsked() = runTest {
        val search = search(address = "192.0.2.20", found = DiscoveredDevice("http://192.0.2.10/onvif/device_service", name = "Porch"))
        state.update { it.copy(form = it.form.copy(username = "admin", password = "secret")) }
        search.detect()
        advanceUntilIdle()
        assertEquals(setOf("192.0.2.20"), onvif.inspected.map { hostAndPort(it).first }.toSet())
    }

    @Test
    fun aFoundCameraIsAskedWhereItWasFoundWhileItsHostStays() = runTest {
        fun firstAsked(url: String, address: String, change: (CameraForm) -> CameraForm): String {
            onvif.inspected.clear()
            state.value = CameraEditorUiState()
            val search = search(address, DiscoveredDevice(url))
            state.update { it.copy(form = change(it.form)) }
            search.detect()
            return onvif.inspected.first()
        }
        val url = "http://camera.example:8899/onvif/service"
        assertEquals(url, firstAsked(url, "camera.example") { it.copy(password = "secret") })
        assertEquals(url, firstAsked(url, "camera.example") { it.copy(port = "554") }, "another port")
        assertEquals(url, firstAsked(url, "camera.example") { it.copy(address = "rtsp://Camera.example/live") }, "written another way")
        val ipv6 = "http://[2001:db8::10]:8899/onvif/service"
        assertEquals(ipv6, firstAsked(ipv6, "[2001:db8::10]") { it.copy(password = "secret") }, "over IPv6")
    }

    @Test
    fun choosingAStreamThatDoesntPlayKeepsTheCameraFound() = runTest {
        val search = foundCamera()
        search.select(found.first().copy(trial = StreamTrial.NoPicture))
        assertTrue(state.value.isFound)
    }

    @Test
    fun lookingForAnotherCameraForgetsTheOneFound() = runTest {
        val search = foundCamera()
        search.findAnother()
        assertFalse(state.value.isFound)
        assertEquals("", state.value.name)
        assertEquals("", state.value.form.url)
        assertEquals("192.168.1.20", state.value.form.address)
    }

    @Test
    fun findingAStreamPicksTheMainOneWithItsSubForGrids() = runTest {
        foundCamera()

        val form = state.value.form
        assertEquals("rtsp://192.168.1.20/main", form.url)
        assertEquals("rtsp://192.168.1.20/sub", form.previewUrl)
        assertEquals("Acme Dome", state.value.name)
        assertEquals(Protocol.Rtsp, form.protocol)
        assertEquals(found.first(), state.value.selectedStream)
        assertEquals("main", state.value.onvif?.profileToken)
    }

    @Test
    fun aSignInTheCameraGivesWithItsStreamIsKeptUnlessTheUserTypedOne() = runTest {
        onvif.device = dome.copy(profiles = dome.profiles.map { it.copy(credentials = Credentials("viewer", "given")) })
        fun signInAfter(username: String, password: String): Pair<String, String> {
            state.value = CameraEditorUiState(form = CameraForm(username = username, password = password))
            search().detect()
            return state.value.form.let { it.username to it.password }
        }
        assertEquals("viewer" to "given", signInAfter("", ""))
        assertEquals("admin" to "typed", signInAfter("admin", "typed"))
    }

    @Test
    fun aSmallerStreamThatDoesNotPlayIsKeptOutOfGrids() = runTest {
        rtsp = Playing { if (it.endsWith("/main")) played(1920, 1080) else StreamTrial.NoPicture }
        foundCamera()

        assertEquals("rtsp://192.168.1.20/main", state.value.form.url)
        assertEquals("", state.value.form.previewUrl)
        assertNull(state.value.trying)
    }

    @Test
    fun theSearchSaysWhichStreamItTriesAndStopsWhenAsked() = runTest {
        onvif.device = dome
        var letGo = false
        rtsp = Playing {
            try {
                awaitCancellation()
            } finally {
                letGo = true
            }
        }
        val search = search()
        search.detect()
        assertEquals(Trying(1, 2), state.value.trying)

        search.stop()
        assertTrue(letGo)
        assertFalse(state.value.isDetecting)
        assertNull(state.value.trying)
        assertNull(state.value.detection)
    }

    @Test
    fun whenNothingPlaysBothStreamFieldsAreLeftEmptyAndSaySo() = runTest {
        // It lists two streams, and neither sends a picture.
        rtsp = Playing { StreamTrial.NoPicture }
        foundCamera()

        val state = state.value
        assertEquals("", state.form.url)
        assertEquals("", state.form.previewUrl)
        assertNull(state.selectedStream)
        assertTrue(state.isMissing(StreamRole.FullScreen))
        assertTrue(state.isMissing(StreamRole.Grids))
        assertEquals(Protocol.Rtsp, state.form.protocol)
        assertFalse(state.isConnected)
        // What failed is still listed, with why.
        assertEquals(2, found.size)
    }

    @Test
    fun aCameraThatAnswersAtNoKnownAddressLeavesTheFieldsEmptyToo() = runTest {
        rtsp = object : RtspProbeRepository {
            override val isSupported = true
            override val isPlayable = true
            override suspend fun probe(url: String, credentials: Credentials?): RtspProbeResult = RtspProbeResult.NotFound
        }
        search().detect()
        advanceUntilIdle()

        val state = state.value
        assertTrue(state.detection is StreamDetection.NotFound)
        assertEquals("", state.form.url)
        assertTrue(state.isMissing(StreamRole.FullScreen))
        assertTrue(state.isMissing(StreamRole.Grids))
    }

    @Test
    fun onlyTheStreamNotFoundIsSaidToBeMissing() = runTest {
        rtsp = Playing { if (it.endsWith("/main")) played(1920, 1080) else StreamTrial.NoPicture }
        foundCamera()

        val state = state.value
        assertEquals("rtsp://192.168.1.20/main", state.form.url)
        assertFalse(state.isMissing(StreamRole.FullScreen))
        assertTrue(state.isMissing(StreamRole.Grids))
    }

    @Test
    fun aCameraWithJustOneStreamIsMissingNothing() = runTest {
        onvif.device = dome.copy(profiles = dome.profiles.filter { it.token == "main" })
        rtsp = Playing { played(1920, 1080) }
        search().detect()
        advanceUntilIdle()

        assertEquals(emptySet(), state.value.unfound)
    }

    @Test
    fun aStreamFilledInByOneSearchGoesWhenTheNextFindsNothing() = runTest {
        var playing = true
        rtsp = Playing { if (playing) played(1920, 1080) else StreamTrial.NoPicture }
        val search = foundCamera()
        assertEquals("rtsp://192.168.1.20/main", state.value.form.url)

        playing = false
        search.detect()
        advanceUntilIdle()
        assertEquals("", state.value.form.url)
        assertTrue(state.value.isMissing(StreamRole.FullScreen))
    }

    @Test
    fun whatWasLearnedIsTriedFirstForTheNextCameraOfTheModel() = runTest {
        // Its ONVIF addresses are wrong; the user's typed path, learned, is right.
        learned.all[CameraModel("Acme", "Dome")] = listOf(StreamPaths("/live/main", "/live/sub"))
        val described = mutableListOf<String>()
        rtsp = object : RtspProbeRepository {
            override val isSupported = true
            override val isPlayable = true
            override suspend fun probe(url: String, credentials: Credentials?): RtspProbeResult {
                described += url
                return if ("/live/" in url) RtspProbeResult.Video("H264", null, null) else RtspProbeResult.NotFound
            }
            override suspend fun tryOut(url: String, credentials: Credentials?): StreamTrial =
                if (url.endsWith("/live/main")) played(1920, 1080) else if (url.endsWith("/live/sub")) played(640, 360) else StreamTrial.NoPicture
        }
        foundCamera()

        assertEquals("rtsp://192.168.1.20:554/live/main", described.first())
        assertEquals("rtsp://192.168.1.20:554/live/main", state.value.form.url)
        assertEquals("rtsp://192.168.1.20:554/live/sub", state.value.form.previewUrl)
        assertEquals(emptySet(), state.value.unfound)
    }

    @Test
    fun theSubStreamHasNoSmallerOneToPairWith() = runTest {
        val search = foundCamera()

        search.select(found.single { it.isSubStream })
        assertEquals("rtsp://192.168.1.20/sub", state.value.form.url)
        assertEquals("", state.value.form.previewUrl)
    }
}

/** A camera with a main stream and a smaller one for grids. */
internal val dome = OnvifDevice(
    deviceServiceUrl = "http://192.168.1.20/onvif/device_service",
    manufacturer = "Acme",
    model = "Dome",
    profiles = listOf(
        OnvifProfile("sub", "Sub", 640, 360, "rtsp://192.168.1.20/sub", null, supportsPtz = false),
        OnvifProfile("main", "Main", 1920, 1080, "rtsp://192.168.1.20/main", null, supportsPtz = false),
    ),
)

internal fun played(width: Int, height: Int) =
    StreamTrial.Played("H264", width, height, 25.0, 250_000, firstPicture = 1.seconds, watched = 4.seconds)

/** RTSP that does as [trial] says when a stream is tried. */
internal class Playing(private val trial: suspend (String) -> StreamTrial) : RtspProbeRepository {
    override val isSupported = true
    override val isPlayable = true
    override suspend fun probe(url: String, credentials: Credentials?): RtspProbeResult = RtspProbeResult.NotFound
    override suspend fun tryOut(url: String, credentials: Credentials?): StreamTrial = trial(url)
}
