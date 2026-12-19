package io.github.tiper.vigil.ui.feed

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SlowStartTest {
    private val background = ArrayDeque<() -> Unit>()
    private val main = ArrayDeque<() -> Unit>()
    private val undone = mutableListOf<String>()
    private val start = SlowStart<String>(
        timeoutNs = 1_000_000L,
        undo = { undone += it },
        inBackground = { background += it },
        onMain = { main += it },
    )

    private fun ArrayDeque<() -> Unit>.runAll() {
        while (isNotEmpty()) removeFirst()()
    }

    @Test
    fun givesWhatStartedInTime() {
        assertTrue(start.start { "recorder" })
        background.runAll()
        assertEquals("recorder", start.stop())
        main.runAll()
        assertEquals(emptyList(), undone)
        assertTrue(start.start { "another" })
    }

    @Test
    fun undoesAStartThatFinishesTooLateAndOnlyThenLetsAnotherBegin() {
        assertTrue(start.start { "recorder" })
        assertNull(start.stop())
        assertFalse(start.start { "another" })

        background.runAll()
        assertFalse(start.start { "another" })
        main.runAll()

        assertEquals(listOf("recorder"), undone)
        assertTrue(start.start { "another" })
    }

    @Test
    fun givesNothingThatIsAboutToBeUndone() {
        start.start { "recorder" }
        start.stop()
        background.runAll()

        assertNull(start.stop())
        main.runAll()
        assertEquals(listOf("recorder"), undone)
    }

    @Test
    fun aLateStartThatFailedOnlyLetsAnotherBegin() {
        start.start { null }
        start.stop()

        background.runAll()
        main.runAll()

        assertEquals(emptyList(), undone)
        assertTrue(start.start { "another" })
    }

    @Test
    fun waitsForAStartOnAnotherThread() {
        val threaded = SlowStart<String>(timeoutNs = 5_000_000_000L, undo = { undone += it }, onMain = { main += it })
        threaded.start { "recorder" }
        assertEquals("recorder", threaded.stop())
    }
}
