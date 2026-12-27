package io.github.tiper.vigil.ui.files

import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
}
