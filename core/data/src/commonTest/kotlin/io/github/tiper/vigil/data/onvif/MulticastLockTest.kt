package io.github.tiper.vigil.data.onvif

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

class MulticastLockTest {
    @Test
    fun isHeldWhileASearchRunsAndLetGoWhenItIsCancelled() = runTest {
        var holders = 0
        val lock = MulticastLock {
            holders++
            { holders-- }
        }
        val started = CompletableDeferred<Unit>()
        val search = launch {
            lock.holding {
                started.complete(Unit)
                awaitCancellation()
            }
        }
        started.await()
        assertEquals(1, holders)

        search.cancel()
        search.join()

        assertEquals(0, holders)
    }
}
