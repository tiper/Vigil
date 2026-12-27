package io.github.tiper.vigil.domain.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CopiedLogTest {
    @Test
    fun feedsComeBeforeTheNotes() {
        assertEquals(
            "Vigil 1.0\nFeeds (UTC):\n10:00:00.000 phone camera viewers: 1\nNotes (UTC):\n10:00:01.000 rtsp: hello",
            copiedLog("1.0", feeds = listOf("10:00:00.000 phone camera viewers: 1"), notes = listOf("10:00:01.000 rtsp: hello")),
        )
    }

    @Test
    fun theOldestGoSoItFitsAnIssue() {
        val line = "x".repeat(99)
        val log = copiedLog("1.0", feeds = List(400) { "feed $it $line" }, notes = List(400) { "note $it $line" })
        assertTrue(log.length <= COPIED_LOG_LIMIT, "${log.length}")
        assertTrue("note 399 " in log && "feed 399 " in log, "the newest of each stay")
        assertTrue("note 0 " !in log && "feed 0 " !in log, "the oldest of each go")
        assertTrue(log.length > COPIED_LOG_LIMIT - 200, "no more go than needed")
    }

    @Test
    fun noSignInsInAnyLine() {
        val log = copiedLog(
            "1.0",
            feeds = listOf("10:00:00.000 rtsp://u:feedsecret@192.0.2.5/live"),
            notes = listOf("10:00:01.000 rtsp: -> DESCRIBE rtsp://192.0.2.5/live?user=admin&password=notesecret"),
        )
        assertTrue("feedsecret" !in log && "notesecret" !in log, log)
    }

    @Test
    fun noHomeFoldersInAnyLine() {
        val log = copiedLog("1.0", feeds = listOf("10:00:00.000 /Users/alice/a"), notes = listOf("10:00:01.000 rtsp: /home/alice/b"))
        assertTrue("alice" !in log && "~/a" in log && "~/b" in log, log)
    }

    @Test
    fun aHomeFolderInAQueryGoesWithWhatLooksLikeIt() {
        val log = copiedLog("1.0", feeds = emptyList(), notes = listOf("10:00:01.000 rtsp: -> PLAY rtsp://192.0.2.5/play?file=/home/alice/clip.mp4&path=/home/live"))
        assertTrue(log.endsWith("rtsp://192.0.2.5/play?file=~/clip.mp4&path=~"), log)
        val short = copiedLog("1.0", feeds = emptyList(), notes = listOf("10:00:01.000 rtsp: -> PLAY rtsp://192.0.2.5/play?file=/home/alice&path=1#t=2"))
        assertTrue(short.endsWith("rtsp://192.0.2.5/play?file=~&path=1#t=2"), short)
    }
}
