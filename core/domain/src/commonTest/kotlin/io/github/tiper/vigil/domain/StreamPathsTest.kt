package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.diagnostics.StreamPathsReport
import io.github.tiper.vigil.domain.model.CameraBrand
import io.github.tiper.vigil.domain.model.CameraModel
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.StreamPaths
import io.github.tiper.vigil.domain.model.rtspPath
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A camera's stream paths, kept and shared with nothing of the camera itself. */
class StreamPathsTest {
    private val admin = Credentials("operator", "s3cr3t-pass")

    @Test
    fun theAddressAndSignInAreLeftOut() {
        val paths = StreamPaths.of("rtsp://operator:s3cr3t-pass@192.168.1.20:8554/live/main", "rtsp://192.168.1.20:8554/live/sub", admin)

        assertEquals(StreamPaths("/live/main", "/live/sub", 8554), paths)
    }

    @Test
    fun theUsualPortIsntKept() {
        assertEquals(StreamPaths("/stream1"), StreamPaths.of("rtsp://camera.local/stream1", null, null))
        assertEquals(StreamPaths("/"), StreamPaths.of("rtsp://10.0.0.5:554", "", null))
        assertEquals(StreamPaths("/?inst=1"), StreamPaths.of("rtsp://10.0.0.5?inst=1", null, null))
        // Detection tries a pasted one the same way.
        assertEquals("/?inst=1", rtspPath("rtsp://10.0.0.5?inst=1"))
        assertEquals(null, rtspPath("rtsp://10.0.0.5/"))
    }

    @Test
    fun aSignInInTheAddressBecomesPlaceholders() {
        val query = StreamPaths.of("rtsp://10.0.0.5/videostream.cgi?user=operator&pwd=s3cr3t-pass&ch=1", null, admin)
        assertEquals("/videostream.cgi?user={user}&pwd={password}&ch=1", query?.main)

        // Some recorders put it in the path, and passwords have underscores too.
        val path = StreamPaths.of("rtsp://10.0.0.5/user=operator_password=pa_ss_channel=1_stream=0.sdp", null, Credentials("operator", "pa_ss"))
        assertEquals("/user={user}_password={password}_channel=1_stream=0.sdp", path?.main)

        // One the user didn't type is still never kept.
        assertEquals("/live?password={password}", StreamPaths.of("rtsp://10.0.0.5/live?password=other", null, null)?.main)
    }

    @Test
    fun theCamerasOwnAddressInThePathBecomesAPlaceholder() {
        assertEquals("/{host}/live", StreamPaths.of("rtsp://10.0.0.5/10.0.0.5/live", null, null)?.main)
    }

    @Test
    fun placeholdersAreFilledForAnotherCamera() {
        val paths = StreamPaths("/live?user={user}&pwd={password}", "/sub", 8554)

        assertEquals("rtsp://10.0.0.9:8554/live?user=admin&pwd=pw", paths.mainUrl("10.0.0.9", 8554, Credentials("admin", "pw")))
        assertEquals("rtsp://[fe80::1]:554/sub", paths.subUrl("fe80::1", 554, null))
    }

    @Test
    fun onlyRtspHasPaths() {
        assertNull(StreamPaths.of("http://10.0.0.5/video.cgi", null, null))
        // A smaller stream on another port isn't one the paths can say.
        assertEquals(StreamPaths("/main"), StreamPaths.of("rtsp://10.0.0.5/main", "rtsp://10.0.0.5:8554/sub", null))
    }

    @Test
    fun theSharedIssueHoldsTheModelAndPathsAndNothingElse() {
        val camera = CameraModel("Acme", "Dome X1", "V5.7.3 build 220112")
        val paths = StreamPaths.of(
            "rtsp://operator:s3cr3t-pass@192.168.1.20:8554/live/main?usr=operator&pwd=s3cr3t-pass",
            "rtsp://operator:s3cr3t-pass@192.168.1.20:8554/live/sub",
            admin,
        )!!

        val text = StreamPathsReport.describe(camera, paths)
        val url = StreamPathsReport.issueUrl(camera, paths)

        assertEquals(
            """
            Camera: Acme Dome X1
            Firmware: V5.7.3 build 220112
            Full screen: /live/main?usr={user}&pwd={password}
            Grids: /live/sub
            RTSP port: 8554
            """.trimIndent(),
            text,
        )
        assertTrue(url.startsWith("https://github.com/tiper/Vigil/issues/new?template=stream-paths.yml&title=Stream%20paths%3A%20Acme%20Dome%20X1&camera="))
        for (secret in listOf("192.168.1.20", "192%2E168", "operator", "s3cr3t")) {
            assertFalse(secret in text, secret)
            assertFalse(secret in url, secret)
        }
    }

    @Test
    fun aCameraIsMatchedByItsMakerAndModel() {
        val catalog = listOf(
            CameraBrand("Acme", "/acme/main", "/acme/sub", makers = listOf("Acme")),
            CameraBrand("Acme Dome X1", "/x1", port = 8554, makers = listOf("Acme"), models = listOf("Dome X1")),
            CameraBrand("Other", "/other", makers = listOf("Other")),
        )

        // The model's own first, however the firmware writes its name, then the maker's.
        assertEquals(
            listOf(StreamPaths("/x1", port = 8554), StreamPaths("/acme/main", "/acme/sub")),
            CameraBrand.pathsFor(CameraModel("ACME Corp.", "dome-x1"), catalog),
        )
        assertEquals(listOf(StreamPaths("/acme/main", "/acme/sub")), CameraBrand.pathsFor(CameraModel("Acme", "Bullet"), catalog))
        assertEquals(emptyList(), CameraBrand.pathsFor(CameraModel("Nobody", "Dome X1"), catalog))
        assertEquals("/Streaming/Channels/101", CameraBrand.pathsFor(CameraModel("HIKVISION", "DS-2CD2143G2-I")).first().main)
    }
}
