package io.github.tiper.vigil.rtsp

import kotlin.test.Test
import kotlin.test.assertEquals

/** Without the log's search for the sign-in: what's shown is clean by itself. */
class ShownAddressTest {
    private val address = RtspUrl.parse("rtsp://admin:Gr8&c%2Fm@cam.local/live?user=admin&pwd=Gr8&c/m#1")
    private val path = "/live?user={user}&pwd={password}"

    private fun shown(uri: String, shownPath: String? = path, base: String = address.toString()) = shownAddress(uri, address, shownPath, base)

    @Test
    fun theAddressAndWhatGoesOnFromItShowTheirPathWithPlaceholders() {
        assertEquals("rtsp://cam.local$path", shown(address.toString()))
        assertEquals("rtsp://cam.local$path/track1", shown("rtsp://cam.local/live?user=admin&pwd=Gr8&c/m#1/track1"))
        // An echo with the sign-in before the host, in another case, on the usual port written out.
        assertEquals("rtsp://cam.local$path/", shown("RTSP://admin:Gr8%26c%2Fm%231@CAM.local:554/live?user=admin&pwd=Gr8&c/m#1/"))
    }

    @Test
    fun aPathThatCantBeShownIsntSpelledOut() {
        assertEquals("rtsp://cam.local/<stream>/track1", shown("rtsp://cam.local/live?user=admin&pwd=Gr8&c/m#1/track1", shownPath = null))
    }

    @Test
    fun anotherPathOrServerIsntSpelledOutButATracksNameStays() {
        val base = "rtsp://cam.local/live/?pwd=Gr8&c/m#1/"
        assertEquals("rtsp://cam.local/<other path>/", shown(base, base = base))
        assertEquals("rtsp://cam.local/<other path>/track1", shown("${base}track1", base = base))
        assertEquals("rtsp://cam.local/<other path>", shown("rtsp://cam.local/live?user=admin&pwd=Gr8&c/m#12"))
        val elsewhere = "rtsp://198.51.100.7/live?pwd=Gr8&c/m#1/"
        assertEquals("<other address>/track1", shown("${elsewhere}track1", base = elsewhere))
        assertEquals("<other address>", shown("rtsps://cam.local/live?user=admin&pwd=Gr8&c/m#1"))
        assertEquals("<other address>", shown("rtsp://[cam/live"))
    }

    @Test
    fun anAddressWithoutItsServerIsShownAsOneOnTheCamera() {
        assertEquals("rtsp://cam.local$path/track1", shown("/live?user=admin&pwd=Gr8&c/m#1/track1"))
        assertEquals("rtsp://cam.local/<other path>", shown("/other?pwd=Gr8&c/m#1"))
        // One with its server but not its scheme is on that server.
        val root = RtspUrl.parse("rtsp://cam.local/")
        assertEquals("<other address>", shownAddress("//operator:Gr8c-m1@198.51.100.7/live", root, "/", root.toString()))
        assertEquals("rtsp://cam.local/track1", shownAddress("//operator:Gr8c-m1@cam.local/track1", root, "/", root.toString()))
        // A track after such a base stays, as after a whole one.
        val live = RtspUrl.parse("rtsp://cam.local/live")
        assertEquals("rtsp://cam.local/<other path>/track1", shownAddress("/other/track1", live, "/live", "/other/"))
        // Not a query of the camera's own after it, as one that goes on from the stream can't hold either.
        assertEquals("rtsp://cam.local/<other path>", shownAddress("/other/track1?x=1", live, "/live", "/other/"))
        assertEquals("rtsp://cam.local/<other path>/track1", shownAddress("//cam.local/other/track1", live, "/live", "//cam.local/other/"))
    }

    @Test
    fun aPathEndingInASlashKeepsTheSlashBeforeATrackButNotTheCamerasQuery() {
        val live = RtspUrl.parse("rtsp://cam.local/live/")
        assertEquals("rtsp://cam.local/<stream>/track1", shownAddress("rtsp://cam.local/live/track1", live, null, live.toString()))
        assertEquals("rtsp://cam.local/live/track1", shownAddress("rtsp://cam.local/live/track1", live, "/live/", live.toString()))
        assertEquals("rtsp://cam.local/<other path>", shownAddress("rtsp://cam.local/live/?pwd=token", live, "/live/", "rtsp://cam.local/live/?pwd=token"))
        val signedIn = RtspUrl.parse("rtsp://cam.local/live?pwd=Gr8c/m1/")
        val shownPath = "/live?pwd={password}"
        assertEquals("rtsp://cam.local$shownPath/track1", shownAddress("rtsp://cam.local/live?pwd=Gr8c/m1/track1", signedIn, shownPath, signedIn.toString()))
    }

    @Test
    fun aTracksRelativeNameIsShownAsItIs() {
        assertEquals("trackID=1", shown("trackID=1"))
    }
}
