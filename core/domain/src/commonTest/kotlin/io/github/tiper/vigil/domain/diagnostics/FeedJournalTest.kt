package io.github.tiper.vigil.domain.diagnostics

import io.github.tiper.vigil.domain.model.FeedFailure
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class FeedJournalTest {
    private val clock = object : Clock {
        var now = Instant.parse("2026-12-13T10:00:00Z")
        override fun now() = now
    }

    private fun advance(by: Duration) {
        clock.now += by
    }

    private val journal = FeedJournal(capacity = 10, clock = clock)

    @Test
    fun eachEventIsALineWithItsTime() {
        journal.record(FeedEvent.Connecting("rtsp:554#1a2b"))
        advance(1200.milliseconds)
        journal.record(FeedEvent.Connected("rtsp:554#1a2b", after = 1200.milliseconds, attempt = 1))
        assertEquals(
            listOf(
                "10:00:00.000 rtsp:554#1a2b connecting",
                "10:00:01.200 rtsp:554#1a2b first picture 1.2 s after connecting (attempt 1)",
            ),
            journal.lines(),
        )
    }

    @Test
    fun theSameEventAgainFoldsIntoTheFirst() {
        journal.record(FeedEvent.Failed("rtsp:554#1a2b", FeedFailure.Unreachable, "SocketTimeoutException"))
        advance(3.seconds)
        journal.record(FeedEvent.Viewers(1))
        advance(3.seconds)
        journal.record(FeedEvent.Failed("rtsp:554#1a2b", FeedFailure.Unreachable, "SocketTimeoutException"))
        advance(3.seconds)
        journal.record(FeedEvent.Failed("rtsp:554#1a2b", FeedFailure.Unreachable, "SocketTimeoutException"))
        assertEquals(
            listOf(
                "10:00:00.000 rtsp:554#1a2b failed: Unreachable (SocketTimeoutException), 3 times, last at 10:00:09.000",
                "10:00:03.000 phone camera viewers: 1",
            ),
            journal.lines(),
        )
    }

    @Test
    fun aStateThatCameBackIsSaidAgainNotFoldedAboveTheOneBetween() {
        journal.record(FeedEvent.NetworkChanged("Wi-Fi"))
        journal.record(FeedEvent.NetworkChanged("mobile data"))
        journal.record(FeedEvent.NetworkChanged("Wi-Fi"))
        journal.record(FeedEvent.Connecting("rtsp:554#1a2b"))
        journal.record(FeedEvent.Closed("rtsp:554#1a2b"))
        journal.record(FeedEvent.Connecting("rtsp:554#1a2b"))
        assertEquals(
            listOf("network: Wi-Fi", "network: mobile data", "network: Wi-Fi", "rtsp:554#1a2b connecting", "rtsp:554#1a2b closed, nobody watching", "rtsp:554#1a2b connecting"),
            journal.lines().map { it.substringAfter(' ') },
        )
    }

    @Test
    fun aDecoderStartedAgainAndAgainFoldsThoughReleasedInBetween() {
        repeat(3) {
            journal.record(FeedEvent.DecoderStarted("c2.android.avc.decoder", 640, 360))
            journal.record(FeedEvent.DecoderReleased("c2.android.avc.decoder", showedPictures = true))
        }
        assertEquals(2, journal.lines().size)
    }

    @Test
    fun aFoldEndsAfterAWhileSoTheLogStillSaysWhen() {
        val failed = FeedEvent.Failed("rtsp:554#1a2b", FeedFailure.Busy, "RtspException")
        journal.record(failed)
        advance(FeedJournal.FOLD + 1.seconds)
        journal.record(failed)
        assertEquals(2, journal.lines().size)
    }

    @Test
    fun theOldestGoPastCapacity() {
        repeat(12) { journal.record(FeedEvent.Viewers(it)) }
        assertEquals((2..11).map { "10:00:00.000 phone camera viewers: $it" }, journal.lines())
    }

    @Test
    fun everyEventSaysWhatHappened() {
        val events = listOf(
            FeedEvent.Stalled("rtsp:554#1a2b", 4500.milliseconds),
            FeedEvent.Stopped("rtsp:554#1a2b", FeedFailure.Dropped, "IOException", played = 3.minutes, lastPicture = 12.seconds),
            FeedEvent.DecoderStarted("c2.android.avc.decoder", 1920, 1080),
            FeedEvent.DecoderFailed("c2.android.avc.decoder", "IllegalStateException"),
            FeedEvent.DecoderReleased("c2.android.avc.decoder", showedPictures = false),
            FeedEvent.NetworkChanged("Wi-Fi, VPN"),
        )
        val journal = FeedJournal(capacity = 10, clock = clock)
        events.forEach(journal::record)
        assertEquals(
            listOf(
                "rtsp:554#1a2b no picture for 4.5 s, then pictures again",
                "rtsp:554#1a2b stopped: Dropped (IOException) after playing 3 min 0 s, last picture 12 s before",
                "decoder c2.android.avc.decoder started, 1920x1080",
                "decoder c2.android.avc.decoder failed: IllegalStateException",
                "decoder c2.android.avc.decoder released without showing a picture",
                "network: Wi-Fi, VPN",
            ),
            journal.lines().map { it.substringAfter(' ') },
        )
    }

    @Test
    fun aFeedIsNamedByItsPortAndAFingerprintAlone() {
        val label = feedLabel("rtsp://admin:s3cret@192.168.1.20:8555/live?user=admin&password=s3cret")
        assertTrue(label.startsWith("rtsp:8555#"), label)
        assertFalse(listOf("admin", "s3cret", "192", "live").any { it in label }, label)
        assertEquals(label, feedLabel("rtsp://other:pw@192.168.1.20:8555/live?user=admin&password=s3cret"), "another sign-in before the host names the same feed")
        // The query is part of the fingerprint, as some recorders tell their cameras apart by it alone.
        assertTrue(feedLabel("rtsp://192.168.1.20/live?channel=1") != feedLabel("rtsp://192.168.1.20/live?channel=2"))
        assertTrue(feedLabel("rtsp://192.168.1.21:8555/live") != label, "another camera, another fingerprint")
        assertTrue(feedLabel("http://cam.home.lan/snap.jpg").startsWith("http:80#"))
        assertTrue(feedLabel("https://[fe80::1]/snap.jpg").startsWith("https:443#"))
    }

    @Test
    fun aCauseKeepsNoAddressOrSignIn() {
        assertEquals("ConnectException", cause(Exception("failed to connect to /192.168.1.20 (port 554)").let { ConnectException(it) }))
    }

    private class ConnectException(cause: Throwable) : Exception("rtsp://admin:pw@192.168.1.20 refused", cause)
}
