package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.CameraModel
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DetectedStream
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.OnvifDevice
import io.github.tiper.vigil.domain.model.OnvifProfile
import io.github.tiper.vigil.domain.model.RtspProbeResult
import io.github.tiper.vigil.domain.model.StreamDetection
import io.github.tiper.vigil.domain.model.StreamPaths
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.StreamTrial
import io.github.tiper.vigil.domain.model.bestFirst
import io.github.tiper.vigil.domain.repository.LearnedStreamPathsRepository
import io.github.tiper.vigil.domain.repository.OnvifRepository
import io.github.tiper.vigil.domain.repository.RtspProbeRepository
import io.github.tiper.vigil.domain.usecase.DetectCameraStreamsUseCase
import io.github.tiper.vigil.domain.DetectCameraStreamsUseCaseTest.FakeOnvif
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource

/** What finding a camera's streams makes of how each one really plays. */
@OptIn(ExperimentalCoroutinesApi::class)
class StreamTrialsTest {
    private val admin = Credentials("admin", "secret")

    @Test
    fun aStreamThatIsDescribedButSendsNothingIsPassedOver() = runTest {
        // Hikvision's path answers, and plays nothing; Uniview's plays.
        val camera = FakeCamera(
            "/Streaming/Channels/101" to StreamTrial.NoPicture,
            "/unicast/c1/s0/live" to played(2560, 1440),
            "/unicast/c1/s1/live" to played(640, 360),
        )

        val found = detect(camera) as StreamDetection.Found

        assertEquals(listOf("/unicast/c1/s0/live", "/unicast/c1/s1/live"), found.paths)
        assertEquals(listOf(false, true), found.streams.map { it.isSubStream })
    }

    @Test
    fun aSmallStreamWhereAnotherBrandHasItsMainOneIsNotTakenForIt() = runTest {
        // Raptor's smaller stream is at Tapo's main path.
        val camera = FakeCamera("/stream0" to played(1920, 1080), "/stream1" to played(640, 360))

        val found = detect(camera) as StreamDetection.Found

        assertEquals(listOf("/stream0", "/stream1"), found.paths)
        assertEquals(listOf(false, true), found.streams.map { it.isSubStream })
        assertEquals("Thingino firmware (Raptor)", found.streams.first().name)
    }

    @Test
    fun aSignInRefusedPartWayEndsTheSearch() = runTest {
        // It says there's no such stream before looking at the sign-in, so only a real path shows it's wrong.
        var refusals = 0
        val camera = object : FakeCamera() {
            override suspend fun probe(url: String, credentials: Credentials?): RtspProbeResult =
                if ("vigil-probe" in url) RtspProbeResult.NotFound else RtspProbeResult.Unauthorized.also { refusals++ }
        }

        assertEquals(StreamDetection.WrongCredentials, detect(camera))
        assertEquals(1, refusals)
    }

    @Test
    fun aCameraThatForbidsTheUserIsNotAskedForAnotherPath() = runTest {
        var asked = 0
        val camera = object : FakeCamera() {
            override suspend fun probe(url: String, credentials: Credentials?): RtspProbeResult =
                if ("vigil-probe" in url) RtspProbeResult.NotFound else RtspProbeResult.Forbidden.also { asked++ }
        }

        assertEquals(StreamDetection.TurnedAway(FeedFailure.NotAllowed), detect(camera))
        assertEquals(1, asked)
    }

    @Test
    fun aCameraWithNoRoomToDescribeIsNotAskedForEveryPath() = runTest {
        var asked = 0
        val camera = object : FakeCamera() {
            override suspend fun probe(url: String, credentials: Credentials?): RtspProbeResult = RtspProbeResult.Busy.also { asked++ }
        }

        assertEquals(StreamDetection.TurnedAway(FeedFailure.Busy), detect(camera))
        assertEquals(1, asked)
    }

    @Test
    fun theSignInACameraGivesWithItsStreamIsUsedToTryIt() = runTest {
        val given = Credentials("viewer", "given")
        val signIns = mutableListOf<Credentials?>()
        val camera = object : FakeCamera("/main" to played(1920, 1080)) {
            override suspend fun tryOut(url: String, credentials: Credentials?): StreamTrial? = super.tryOut(url, credentials).also { signIns += credentials }
        }
        val onvif = FakeOnvif { url ->
            if (":80/" !in url) error("Connection refused")
            OnvifDevice(url, "Acme", "X1", listOf(OnvifProfile("main", "Main", 1920, 1080, "rtsp://192.0.2.5:554/main", null, supportsPtz = false, credentials = given)))
        }

        DetectCameraStreamsUseCase(onvif, camera)("192.0.2.5", null, Credentials("", ""))
        DetectCameraStreamsUseCase(onvif, camera)("192.0.2.5", null, admin)

        assertEquals(listOf<Credentials?>(given, admin), signIns)
    }

    @Test
    fun aUserForbiddenWhenPlayingEndsTheSearchWithoutBlamingThePassword() = runTest {
        val camera = FakeCamera("/main" to StreamTrial.Forbidden, "/sub" to StreamTrial.Forbidden)

        assertEquals(StreamDetection.TurnedAway(FeedFailure.NotAllowed), detect(camera, onvif("/main", "/sub")))
        assertEquals(listOf("/main"), camera.tried)
    }

    @Test
    fun aSignInRefusedWhenPlayingEndsTheSearch() = runTest {
        val camera = FakeCamera("/main" to StreamTrial.Unauthorized, "/sub" to StreamTrial.Unauthorized)

        assertEquals(StreamDetection.WrongCredentials, detect(camera, onvif("/main", "/sub")))
        assertEquals(listOf("/main"), camera.tried)
    }

    @Test
    fun whatTheCameraListsIsMeasuredNotBelieved() = runTest {
        // It says 1080p, and sends less.
        val camera = FakeCamera("/main" to played(1280, 720), "/sub" to played(640, 360))

        val found = detect(camera, onvif("/main", "/sub")) as StreamDetection.Found

        assertEquals("Acme X1", found.model.toString())
        assertEquals(1280 to 720, found.streams.first().let { it.width to it.height })
        assertEquals(listOf("/main", "/sub"), camera.tried)
        assertTrue(camera.asked.isEmpty(), "nothing is guessed when the camera's own streams play")
    }

    @Test
    fun listedStreamsThatAreNotThereAreLookedForElsewhere() = runTest {
        val camera = FakeCamera("/stream1" to played(1920, 1080), "/stream2" to played(640, 360))

        val found = detect(camera, onvif("/wrong", "/wrong2")) as StreamDetection.Found

        assertEquals(listOf("/stream1", "/stream2"), found.paths)
        assertEquals("http://192.0.2.5:80/onvif/device_service", found.streams.first().onvif?.deviceServiceUrl, "pan and tilt still go by ONVIF")
    }

    @Test
    fun listedStreamsAreStillOfferedWhenNothingPlays() = runTest {
        val camera = FakeCamera("/main" to StreamTrial.NoPicture, "/sub" to StreamTrial.NoPicture, described = false)

        val found = detect(camera, onvif("/main", "/sub")) as StreamDetection.Found

        assertEquals(listOf("/main", "/sub"), found.paths)
        assertEquals(listOf<StreamTrial?>(StreamTrial.NoPicture, StreamTrial.NoPicture), found.streams.map { it.trial })
        assertTrue(found.streams.none { it.isSubStream }, "nothing known to fail goes to grids")
    }

    @Test
    fun aCameraWithOneStreamHasNoneForGrids() = runTest {
        val found = detect(FakeCamera("/live" to played(1920, 1080))) as StreamDetection.Found

        assertEquals(listOf("/live"), found.paths)
        assertEquals(listOf(false), found.streams.map { it.isSubStream })
    }

    @Test
    fun streamsAreTriedOneAtATime() = runTest {
        val camera = FakeCamera("/main" to played(1920, 1080), "/sub" to played(640, 360), limit = 1)
        val progress = mutableListOf<Pair<Int, Int>>()

        val found = detect(camera, onvif("/main", "/sub")) { number, of -> progress += number to of } as StreamDetection.Found

        assertTrue(found.streams.all { it.trial is StreamTrial.Played })
        assertEquals(1, camera.mostAtOnce)
        assertEquals(listOf(1 to 2, 2 to 2), progress)
    }

    @Test
    fun aCameraSlowToFreeAPlaceIsAskedAgain() = runTest {
        val camera = FakeCamera("/main" to played(1920, 1080), "/sub" to played(640, 360), limit = 1, freesAfter = 1.seconds, clock = testTimeSource)

        val found = detect(camera, onvif("/main", "/sub")) as StreamDetection.Found

        assertTrue(found.streams.all { it.trial is StreamTrial.Played })
    }

    @Test
    fun aCameraWithNoRoomIsNotAskedForEveryBrandsPaths() = runTest {
        val camera = FakeCamera("/main" to played(1920, 1080), "/sub" to played(640, 360), limit = 0)

        val found = detect(camera, onvif("/main", "/sub")) as StreamDetection.Found

        assertEquals(StreamTrial.Refused, found.streams.first().trial)
        assertTrue(camera.asked.isEmpty())
    }

    @Test
    fun videoVigilCannotPlayIsNamed() = runTest {
        val camera = FakeCamera("/main" to StreamTrial.Unsupported("MP4V-ES"))

        assertEquals(StreamDetection.UnsupportedCodec("MP4V-ES"), detect(camera, onvif("/main")))
        assertTrue(camera.asked.isEmpty())
    }

    @Test
    fun aSilentPortIsTriedOnce() = runTest {
        val camera = FakeCamera("/main" to StreamTrial.Unreachable, "/sub" to StreamTrial.Unreachable, described = false)
        detect(camera, onvif("/main", "/sub"))
        assertEquals(listOf("/main"), camera.tried)
    }

    @Test
    fun theSearchEndsInTimeWithWhatItHas() = runTest {
        // A recorder whose first channel plays and the rest never say anything.
        val camera = object : FakeCamera("/main" to played(1920, 1080)) {
            override suspend fun tryOut(url: String, credentials: Credentials?): StreamTrial? =
                if (url.endsWith("/main")) super.tryOut(url, credentials) else awaitCancellation()
        }

        val found = detect(camera, onvif("/main", "/sub")) as StreamDetection.Found

        assertEquals(60_000, currentTime)
        assertEquals(listOf(true, false), found.streams.map { it.trial is StreamTrial.Played })
        assertEquals(listOf(false, true), found.streams.map { it.isSubStream }, "one there was no time for is taken at the camera's word")
    }

    @Test
    fun stoppingLetsGoOfTheCamera() = runTest {
        val camera = FakeCamera("/main" to played(1920, 1080))
        val job = launch { detect(camera, onvif("/main")) }
        runCurrent()
        assertEquals(1, camera.open)

        job.cancel()
        runCurrent()
        assertEquals(0, camera.open)
    }

    @Test
    fun aStreamThisDeviceCannotDecodeComesAfterOneItCan() {
        val ranked = listOf(
            stream("4k", played(3840, 2160, codec = "H265", isDecodable = false)),
            stream("hd", played(1920, 1080, isDecodable = true)),
            stream("sd", played(640, 360, isDecodable = true)),
        ).bestFirst()

        assertEquals(listOf("hd", "sd", "4k"), ranked.map { it.name })
        assertEquals(listOf(false, true, false), ranked.map { it.isSubStream })
    }

    @Test
    fun aStreamThatStallsComesAfterOneThatDoesNot() {
        val ranked = listOf(stream("main", played(1920, 1080, stalled = 3.seconds)), stream("sub", played(640, 360))).bestFirst()
        assertEquals(listOf("sub", "main"), ranked.map { it.name })
        assertTrue(ranked.none { it.isSubStream }, "the bigger one is no lighter for grids")
    }

    @Test
    fun aStallingSmallStreamIsKeptOutOfGrids() {
        val ranked = listOf(stream("main", played(1920, 1080)), stream("sub", played(640, 360, stalled = 4.seconds))).bestFirst()
        assertEquals(listOf(false, false), ranked.map { it.isSubStream })
    }

    @Test
    fun gridsGetTheBiggestThatFitsOneElseTheSmallest() {
        val main = stream("main", played(2560, 1440))
        val hd = stream("hd", played(1280, 720))
        val full = stream("full", played(1920, 1080))
        val sd = stream("sd", played(704, 576))
        val tiny = stream("tiny", played(320, 180))

        assertEquals(listOf("main", "sd", "tiny", "hd"), listOf(tiny, hd, main, sd).bestFirst().map { it.name })
        assertEquals(listOf("main", "hd", "full"), listOf(full, hd, main).bestFirst().map { it.name })
    }

    @Test
    fun theSamePictureForLessDataGoesToGrids() {
        val ranked = listOf(stream("main", played(1920, 1080, bytes = 500_000)), stream("light", played(1920, 1080, bytes = 100_000, fps = 10.0))).bestFirst()
        assertEquals(listOf("main" to false, "light" to true), ranked.map { it.name to it.isSubStream })
    }

    @Test
    fun pathsLearnedForTheModelAreTriedBeforeAnyGuess() = runTest {
        // Its ONVIF address sends nothing; the path a user typed for another of its model plays.
        val camera = FakeCamera(
            "/broken" to StreamTrial.NoPicture,
            "/custom/main" to played(1920, 1080),
            "/custom/sub" to played(640, 360),
            "/Streaming/Channels/101" to played(1280, 720),
        )
        val learned = Learned(CameraModel("Acme", "X1") to StreamPaths("/custom/main", "/custom/sub"))

        val found = DetectCameraStreamsUseCase(onvif("/broken"), camera, learned)("192.0.2.5", null, admin) as StreamDetection.Found

        assertEquals("/custom/main", camera.asked.first())
        assertEquals(listOf("/custom/main", "/custom/sub"), found.paths)
        assertEquals(listOf(false, true), found.streams.map { it.isSubStream })
        assertEquals(CameraModel("Acme", "X1"), found.model)
    }

    @Test
    fun pathsLearnedForAnotherModelAreNot() = runTest {
        val camera = FakeCamera("/broken" to StreamTrial.NoPicture, "/custom/main" to played(1920, 1080))
        val learned = Learned(CameraModel("Acme", "X2") to StreamPaths("/custom/main"))

        DetectCameraStreamsUseCase(onvif("/broken"), camera, learned)("192.0.2.5", null, admin)

        assertTrue(camera.asked.first() != "/custom/main")
    }

    @Test
    fun aLearnedPathGetsThisCamerasSignInWhereItAsksForOne() = runTest {
        val camera = FakeCamera("/broken" to StreamTrial.NoPicture, "/live?user=admin&pwd=secret" to played(1920, 1080))
        val learned = Learned(CameraModel("Acme", "X1") to StreamPaths("/live?user={user}&pwd={password}"))

        val found = DetectCameraStreamsUseCase(onvif("/broken"), camera, learned)("192.0.2.5", null, admin) as StreamDetection.Found

        assertEquals(listOf("/live?user=admin&pwd=secret"), found.paths)
    }

    @Test
    fun theMakersPathsGoBeforeTheRestOfTheBrands() = runTest {
        // Reolink is far down the list; its camera says who made it.
        val camera = FakeCamera("/broken" to StreamTrial.NoPicture, "/h264Preview_01_main" to played(2560, 1440), "/h264Preview_01_sub" to played(640, 360))
        val onvif = FakeOnvif { url ->
            if (":80/" !in url) error("Connection refused")
            OnvifDevice(url, "Reolink", "RLC-510A", listOf(OnvifProfile("main", "main", 2560, 1440, "rtsp://192.0.2.5:554/broken", null, supportsPtz = false)))
        }

        val found = detect(camera, onvif) as StreamDetection.Found

        assertEquals("/h264Preview_01_main", camera.asked.first())
        assertEquals(listOf("/h264Preview_01_main", "/h264Preview_01_sub"), found.paths)
    }

    @Test
    fun aCameraFoundAtNoAddressStillSaysWhatItIs() = runTest {
        val onvif = FakeOnvif { url ->
            if (":80/" !in url) error("Connection refused")
            OnvifDevice(url, "Acme", "X1", emptyList(), firmware = "1.0")
        }

        assertEquals(StreamDetection.NotFound(CameraModel("Acme", "X1", "1.0")), detect(FakeCamera(), onvif))
    }

    @Test
    fun noAddressIsDescribedTwiceInOneSearch() = runTest {
        // Its maker's paths come first and are among the brands' guessed later; none plays.
        val camera = FakeCamera("/h264Preview_01_main" to StreamTrial.NoPicture, "/h264Preview_01_sub" to StreamTrial.NoPicture)
        val onvif = FakeOnvif { url ->
            if (":80/" !in url) error("Connection refused")
            OnvifDevice(url, "Reolink", "RLC-510A", emptyList())
        }

        detect(camera, onvif)

        assertEquals(camera.asked.distinct(), camera.asked)
    }

    /** Paths learned on this device, for each model. */
    private class Learned(vararg learned: Pair<CameraModel, StreamPaths>) : LearnedStreamPathsRepository {
        private val learned = learned.toList()

        override suspend fun learned(camera: CameraModel): List<StreamPaths> = learned.filter { it.first == camera.copy(firmware = null) }.map { it.second }

        override suspend fun learn(camera: CameraModel, paths: StreamPaths) = error("Not learned here")
    }

    private suspend fun detect(camera: FakeCamera, onvif: OnvifRepository = FakeOnvif { error("No ONVIF") }, onTrial: (Int, Int) -> Unit = { _, _ -> }) =
        DetectCameraStreamsUseCase(onvif, camera)("192.0.2.5", null, admin, onTrial = onTrial)

    private val StreamDetection.Found.paths get() = streams.map { "/" + it.source.url.substringAfter("://").substringAfter('/') }

    private fun stream(name: String, trial: StreamTrial.Played) =
        DetectedStream(StreamSource.Rtsp("rtsp://192.0.2.5/$name"), name, width = trial.width, height = trial.height, trial = trial)

    private fun played(
        width: Int,
        height: Int,
        codec: String = "H264",
        bytes: Long = 250_000,
        fps: Double = 25.0,
        stalled: Duration = Duration.ZERO,
        isDecodable: Boolean? = null,
    ) = StreamTrial.Played(codec, width, height, fps, bytes, firstPicture = 1.seconds, watched = 4.seconds, stalled = stalled, isDecodable = isDecodable)

    /** An ONVIF camera listing [paths], which says the first is 1080p and the rest small. */
    private fun onvif(vararg paths: String): OnvifRepository = FakeOnvif { url ->
        if (":80/" !in url) error("Connection refused")
        OnvifDevice(
            url, "Acme", "X1",
            paths.mapIndexed { i, path ->
                OnvifProfile(path, path, if (i == 0) 1920 else 640, if (i == 0) 1080 else 360, "rtsp://192.0.2.5:554$path", null, supportsPtz = true)
            },
        )
    }

    /**
     * A camera with a stream at each of [streams]' paths, which plays as it says.
     *
     * @param limit how many viewers it takes at once.
     * @param freesAfter how long it holds on to a viewer's place once they've gone, by [clock].
     * @param described whether it says it has the streams, when asked without playing them.
     */
    private open class FakeCamera(
        vararg streams: Pair<String, StreamTrial>,
        private val limit: Int = 4,
        private val freesAfter: Duration = Duration.ZERO,
        private val described: Boolean = true,
        private val clock: TimeSource = TimeSource.Monotonic,
    ) : RtspProbeRepository {
        private val streams = streams.toMap()
        private var left: TimeMark? = null
        val asked = mutableListOf<String>()
        val tried = mutableListOf<String>()
        var open = 0
        var mostAtOnce = 0
        override val isSupported = true
        override val isPlayable = true

        override suspend fun probe(url: String, credentials: Credentials?): RtspProbeResult {
            val path = path(url)
            asked += path
            val played = streams[path].takeIf { described } ?: return RtspProbeResult.NotFound
            return (played as? StreamTrial.Played)?.let { RtspProbeResult.Video(it.codec, null, null) } ?: RtspProbeResult.Video("H264", null, null)
        }

        override suspend fun tryOut(url: String, credentials: Credentials?): StreamTrial? {
            val path = path(url)
            tried += path
            val trial = streams[path] ?: return StreamTrial.NotFound
            if (open >= limit || left?.let { it.elapsedNow() < freesAfter } == true) return StreamTrial.Refused
            open++
            mostAtOnce = maxOf(mostAtOnce, open)
            try {
                delay(5.seconds)
                return trial
            } finally {
                open--
                left = clock.markNow()
            }
        }

        private fun path(url: String) = "/" + url.substringAfter("://").substringAfter('/')
    }
}
