package io.github.tiper.vigil.ui.files

import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class LaunchOnTest {
    @Test
    fun worksOnTheDiskAndHandsTheResultBackOnTheCallersDispatcher() = runTest {
        // Each on its own scheduler, so one can run while the other waits.
        val mainScheduler = TestCoroutineScheduler()
        val main = StandardTestDispatcher(mainScheduler, name = "main")
        val disk = StandardTestDispatcher(testScheduler, name = "disk")
        var workedOn: ContinuationInterceptor? = null
        val done = mutableListOf<Boolean>()

        CoroutineScope(main).launchOn(disk, { workedOn = currentCoroutineContext()[ContinuationInterceptor]; true }) { done += it }
        mainScheduler.advanceUntilIdle()
        // The caller doesn't do the work, nor wait for it.
        assertNull(workedOn)

        testScheduler.advanceUntilIdle()
        assertSame(disk, workedOn)
        assertEquals(emptyList(), done)

        mainScheduler.advanceUntilIdle()
        assertEquals(listOf(true), done)
    }

    @Test
    fun finishesTheWorkWhenTheCallerGoesMidway() = runTest {
        val mainScheduler = TestCoroutineScheduler()
        val caller = CoroutineScope(StandardTestDispatcher(mainScheduler, name = "main"))
        val slow = CompletableDeferred<Unit>()
        var finished = false
        val done = mutableListOf<Boolean>()

        caller.launchOn(StandardTestDispatcher(testScheduler, name = "disk"), { slow.await(); finished = true; true }) { done += it }
        mainScheduler.advanceUntilIdle()
        testScheduler.advanceUntilIdle()
        // The screen goes, as when the user leaves Settings mid-export.
        caller.cancel()
        slow.complete(Unit)
        testScheduler.advanceUntilIdle()
        mainScheduler.advanceUntilIdle()

        // A file half written, or never written after the user picked it, is worse than a slow one.
        assertTrue(finished)
        assertEquals(emptyList(), done)
    }

    @Test
    fun startsTheWorkEvenWhenTheCallerGoesBeforeItRuns() = runTest {
        val mainScheduler = TestCoroutineScheduler()
        val caller = CoroutineScope(StandardTestDispatcher(mainScheduler, name = "main"))
        var finished = false
        val done = mutableListOf<Boolean>()

        caller.launchOn(StandardTestDispatcher(testScheduler, name = "disk"), { finished = true; true }) { done += it }
        caller.cancel()
        mainScheduler.advanceUntilIdle()
        testScheduler.advanceUntilIdle()
        mainScheduler.advanceUntilIdle()

        assertTrue(finished)
        assertEquals(emptyList(), done)
    }
}
