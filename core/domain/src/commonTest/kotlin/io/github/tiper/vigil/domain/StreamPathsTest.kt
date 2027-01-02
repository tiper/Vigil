package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.diagnostics.StreamPathsReport
import io.github.tiper.vigil.domain.diagnostics.withoutSignIns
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
        val paths = StreamPaths.of("rtsp://operator:s3cr3t-pass@192.0.2.20:8554/live/main", "rtsp://192.0.2.20:8554/live/sub", admin)

        assertEquals(StreamPaths("/live/main", "/live/sub", 8554), paths)
    }

    @Test
    fun aPathThatLooksLikeAHomeFolderIsKept() {
        assertEquals("/home/live", StreamPaths.of("rtsp://192.0.2.5/home/live", null, null)?.main)
    }

    @Test
    fun theUsualPortIsntKept() {
        assertEquals(StreamPaths("/stream1"), StreamPaths.of("rtsp://camera.local/stream1", null, null))
        assertEquals(StreamPaths("/"), StreamPaths.of("rtsp://192.0.2.5:554", "", null))
        assertEquals(StreamPaths("/?inst=1"), StreamPaths.of("rtsp://192.0.2.5?inst=1", null, null))
        // Detection tries a pasted one the same way.
        assertEquals("/?inst=1", rtspPath("rtsp://192.0.2.5?inst=1"))
        assertEquals(null, rtspPath("rtsp://192.0.2.5/"))
    }

    @Test
    fun aPathStartsAfterAPasswordWithAQuestionMark() {
        assertEquals("/live", rtspPath("rtsp://admin:hun?ter22@camera/live"))
        assertEquals(StreamPaths("/live"), StreamPaths.of("rtsp://admin:hun?ter22@camera/live", null, null))
    }

    @Test
    fun aSignInInTheAddressBecomesPlaceholders() {
        val query = StreamPaths.of("rtsp://192.0.2.5/videostream.cgi?user=operator&pwd=s3cr3t-pass&ch=1", null, admin)
        assertEquals("/videostream.cgi?user={user}&pwd={password}&ch=1", query?.main)
        val vstarcam = StreamPaths.of("rtsp://192.0.2.5/live?loginuse=operator&loginpas=s3cr3t-pass", null, admin)
        assertEquals("/live?loginuse={user}&loginpas={password}", vstarcam?.main)

        // Some recorders put it in the path, and passwords have underscores too.
        val path = StreamPaths.of("rtsp://192.0.2.5/user=operator_password=pa_ss_channel=1_stream=0.sdp", null, Credentials("operator", "pa_ss"))
        assertEquals("/user={user}_password={password}_channel=1_stream=0.sdp", path?.main)
        val query2 = StreamPaths.of("rtsp://192.0.2.5/user=operator_password=pa_ss?channel=1", null, Credentials("operator", "pa_ss"))
        assertEquals("/user={user}_password={password}?channel=1", query2?.main)

        // One the user didn't type is still never kept.
        assertEquals("/live?password={password}", StreamPaths.of("rtsp://192.0.2.5/live?password=other", null, null)?.main)
    }

    @Test
    fun aPasswordEncodedOtherwiseOutsideAFieldIsntShared() {
        // Encoded as Vigil fills it in, it's swapped like one typed as it is.
        assertEquals("/{password}_channel=1", StreamPaths.of("rtsp://192.0.2.5/Gr8%26c%2Fm%231_channel=1", null, Credentials("operator", "Gr8&c/m#1"))?.main)
        // Encoded any other way, the camera takes it only as it was given.
        assertNull(StreamPaths.of("rtsp://192.0.2.5/Gr8%26c%2fm%231_channel=1", null, Credentials("operator", "Gr8&c/m#1")))
        assertNull(StreamPaths.of("rtsp://192.0.2.5/Gr8%40c%2Fm%231_channel=1", null, Credentials("operator", "Gr8@c/m#1")))
        // Nor one that can't be decoded, as it may hide one.
        assertNull(StreamPaths.of("rtsp://192.0.2.5/Gr8%26c%2fm%231?x=%ZZ", null, Credentials("operator", "Gr8&c/m#1")))
        // A stray `%` doesn't stop the rest decoding, so one there is still found, and one without is clean.
        assertNull(StreamPaths.of("rtsp://192.0.2.5/Gr8%26c%2fm%231%", null, Credentials("operator", "Gr8&c/m#1")))
        assertNull(StreamPaths.of("rtsp://192.0.2.5/live%20x%2/Gr8%26c%2fm%231", null, Credentials("operator", "Gr8&c/m#1")))
        assertEquals("/live%20x%", StreamPaths.of("rtsp://192.0.2.5/live%20x%", null, Credentials("operator", "Gr8&c/m#1"))?.main)
    }

    @Test
    fun theCamerasOwnAddressInThePathBecomesAPlaceholder() {
        assertEquals("/{host}/live", StreamPaths.of("rtsp://192.0.2.5/192.0.2.5/live", null, null)?.main)
        // Only where it's the whole of a part: a camera named like a path's word keeps the path.
        assertEquals("/cam/realmonitor?channel=1", StreamPaths.of("rtsp://cam/cam/realmonitor?channel=1", null, null)?.main)
    }

    @Test
    fun aSignInWithNoUserNameIsStillTakenOut() {
        // Typed in the address, or a password-only camera.
        assertEquals(
            "/user={user}_password={password}_channel=1_stream=0.sdp",
            StreamPaths.of("rtsp://admin:pa_ss@192.0.2.5/user=admin_password=pa_ss_channel=1_stream=0.sdp", null, null)?.main,
        )
        assertEquals("/live?pwd={password}", StreamPaths.of("rtsp://192.0.2.5/live?pwd=pa_ss", null, Credentials("", "pa_ss"))?.main)
    }

    @Test
    fun pathsThatMayStillHoldASignInArentKept() {
        // Where a password Vigil wasn't told ends can't be known: an underscore may be part of it.
        assertNull(StreamPaths.of("rtsp://192.0.2.5/user=admin_password=ab_cd_channel=1.sdp", null, null))
        // A query's field ends where the next begins, so it's taken out whole.
        assertEquals("/live?password={password}&ch=1", StreamPaths.of("rtsp://192.0.2.5/live?password=a_b&ch=1", null, null)?.main)
        // Too short a password to swap out everywhere, which shows up in the path.
        assertNull(StreamPaths.of("rtsp://192.0.2.5/Streaming/Channels/101", null, Credentials("admin", "10")))
        assertEquals(StreamPaths("/live/main"), StreamPaths.of("rtsp://192.0.2.5/live/main", null, Credentials("admin", "9z")))
        // Nor anything that points at a device: another address, or a MAC.
        assertNull(StreamPaths.of("rtsp://192.0.2.5/relay/198.51.100.7/live", null, null))
        assertNull(StreamPaths.of("rtsp://192.0.2.5/live/00:11:22:33:44:55", null, null))
        // Nor a password that runs on past the one Vigil knows.
        assertNull(StreamPaths.of("rtsp://192.0.2.5/live-password=abcSECRET", null, Credentials("admin", "abc")))
        assertNull(StreamPaths.of("rtsp://192.0.2.5/password=abc_SECRET", null, Credentials("admin", "abc")))
        assertNull(StreamPaths.of("rtsp://192.0.2.5/password=abc_SECRET=value", null, Credentials("admin", "abc")))
        assertNull(StreamPaths.of("rtsp://192.0.2.5/password=abc/secret", null, Credentials("admin", "abc")))
        // Nor a sign-in that holds another address, with all that follows it.
        assertNull(StreamPaths.of("rtsp://192.0.2.5/?token=rtsp://relay/live&sid=private", null, null))
        assertNull(StreamPaths.of("rtsp://192.0.2.5/live", "rtsp://192.0.2.5/password=abc_SECRET", Credentials("admin", "abc")))
        // Nor the grid stream's.
        assertNull(StreamPaths.of("rtsp://192.0.2.5/live", "rtsp://192.0.2.5/sub_password=x_y", null))
    }

    @Test
    fun placeholdersAreFilledForAnotherCamera() {
        val paths = StreamPaths("/live?user={user}&pwd={password}", "/sub", 8554)

        assertEquals("rtsp://198.51.100.9:8554/live?user=admin&pwd=pw", paths.mainUrl("198.51.100.9", 8554, Credentials("admin", "pw")))
        assertEquals("rtsp://[fe80::1]:554/sub", paths.subUrl("fe80::1", 554, null))
    }

    @Test
    fun aSignInFilledInIsPercentEncoded() {
        val paths = StreamPaths("/live?user={user}&pwd={password}", "/user={user}_password={password}_channel=1")
        val odd = Credentials("ad min", "p&ss#1 /?=%;+{password}")

        assertEquals(
            "rtsp://198.51.100.9:554/live?user=ad%20min&pwd=p%26ss%231%20%2F%3F%3D%25%3B%2B%7Bpassword%7D",
            paths.mainUrl("198.51.100.9", 554, odd),
        )
        assertEquals("rtsp://198.51.100.9:554/user=ad%20min_password=p%26ss%231%20%2F%3F%3D%25%3B%2B%7Bpassword%7D_channel=1", paths.subUrl("198.51.100.9", 554, odd))
        // Anything past ASCII as its UTF-8 bytes.
        assertEquals(
            "rtsp://198.51.100.9:554/live?user=admin&pwd=p%C3%A4ssw%C3%B6rd%F0%9F%93%B7",
            paths.mainUrl("198.51.100.9", 554, Credentials("admin", "pässwörd\uD83D\uDCF7")),
        )
        // An ordinary one goes as it always has.
        val plain = Credentials("admin", "Az09-._~!\$'()*,:@")
        assertEquals("rtsp://198.51.100.9:554/live?user=admin&pwd=Az09-._~!\$'()*,:@", paths.mainUrl("198.51.100.9", 554, plain))
    }

    @Test
    fun anEncodedSignInIsTakenOutToo() {
        val odd = Credentials("admin", "p&ss#1 /word")
        val paths = StreamPaths("/live?user={user}&pwd={password}")
        val url = paths.mainUrl("198.51.100.9", 554, odd)

        assertEquals(paths, StreamPaths.of(url, null, odd))
        assertEquals(paths, StreamPaths.of("rtsp://198.51.100.9/live?user=admin&pwd=p%26ss%231%20%2Fword", null, odd))
        val inPath = StreamPaths("/user={user}_password={password}_channel=1")
        assertEquals(inPath, StreamPaths.of(inPath.mainUrl("198.51.100.9", 554, odd), null, odd))
        // And the log's cleaning leaves nothing of it.
        assertEquals("rtsp://198.51.100.9:554/live?user=<hidden>&pwd=<hidden>", withoutSignIns(url))
    }

    @Test
    fun aPasswordWithinAPlaceholderLeavesItWhole() {
        // One sign-in's password is part of the word `password` the other's is swapped for.
        val paths = StreamPaths.of("rtsp://operator:s3cr3t@192.0.2.5/live/s3cr3t", null, Credentials("operator", "ass"))
        assertEquals("/live/{password}", paths?.main)
        assertEquals("/live/{password}", StreamPaths.of("rtsp://operator:s3cr3t@192.0.2.5/live/s3cr3t", null, Credentials("operator", "word"))?.main)
        // Nor is a user name spelled like the placeholder.
        assertEquals("/live/{password}", StreamPaths.of("rtsp://192.0.2.5/live/s3cr3t", null, Credentials("{password}", "s3cr3t"))?.main)
        // Two that overlap go as one.
        assertEquals("/live/{password}", StreamPaths.of("rtsp://operator:abcdef@192.0.2.5/live/xabcdef", null, Credentials("operator", "xabc"))?.main)
    }

    @Test
    fun aPasswordOnlyPartlyFoundIsNotLeftBehind() {
        // The typed one starts the address's, which spells a letter its own way, so only the typed one is found.
        assertNull(StreamPaths.of("rtsp://operator:abc%26S3cr3tTail@192.0.2.5/live/abc%26%533cr3tTail", null, Credentials("operator", "abc&")))
    }

    @Test
    fun onlyRtspHasPaths() {
        assertNull(StreamPaths.of("http://192.0.2.5/video.cgi", null, null))
        // A smaller stream on another port isn't one the paths can say.
        assertEquals(StreamPaths("/main"), StreamPaths.of("rtsp://192.0.2.5/main", "rtsp://192.0.2.5:8554/sub", null))
    }

    @Test
    fun theSharedIssueHoldsTheModelAndPathsAndNothingElse() {
        val camera = CameraModel("Acme", "Dome X1", "V5.7.3 build 220112")
        val paths = StreamPaths.of(
            "rtsp://operator:s3cr3t-pass@192.0.2.20:8554/live/main?usr=operator&pwd=s3cr3t-pass",
            "rtsp://operator:s3cr3t-pass@192.0.2.20:8554/live/sub",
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
        for (secret in listOf("192.0.2.20", "192%2E0%2E2", "operator", "s3cr3t")) {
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
