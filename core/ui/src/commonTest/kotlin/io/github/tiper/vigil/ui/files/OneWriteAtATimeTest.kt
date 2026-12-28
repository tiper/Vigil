package io.github.tiper.vigil.ui.files

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

@OptIn(ExperimentalCoroutinesApi::class)
class OneWriteAtATimeTest {
    @Test
    fun overlappingWritesDontMix() = runTest {
        val disk = StandardTestDispatcher(testScheduler, name = "disk")
        val file = StringBuilder()
        // Empties the file, then writes a character at a time, as a slow drive takes it.
        suspend fun write(text: String) = oneWriteAtATime {
            file.clear()
            text.forEach { file.append(it); yield() }
            true
        }

        launchOn(disk, { write("a longer list") }) {}
        launchOn(disk, { write("short") }) {}
        advanceUntilIdle()

        assertEquals("short", file.toString())
    }

    @Test
    fun aStuckWriteDoesntHoldUpTheNextForever() = runTest {
        val disk = StandardTestDispatcher(testScheduler, name = "disk")
        // launchOn can't stop a write, as one blocked on a stalled cloud provider can't be.
        val stuck = CompletableDeferred<Unit>()
        val saved = mutableListOf<Boolean>()
        var nextRan = false

        launchOn(disk, { oneWriteAtATime { stuck.await(); true } }) { saved += it }
        runCurrent()
        launchOn(disk, { oneWriteAtATime { nextRan = true; true } }) { saved += it }
        advanceTimeBy(10.minutes)
        val savedWhileStuck = saved.toList()

        // Giving up mustn't keep the lock, so writes run again once the stuck one ends.
        stuck.complete(Unit)
        launchOn(disk, { oneWriteAtATime { true } }) { saved += it }
        advanceUntilIdle()

        // Not saved, rather than waiting with nothing said.
        assertEquals(listOf(false), savedWhileStuck)
        assertEquals(false, nextRan)
        assertEquals(listOf(false, true, true), saved)
    }
}
