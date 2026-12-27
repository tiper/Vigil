package io.github.tiper.vigil.ui.files

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class LatestReadTest {
    @Test
    fun aSlowEarlierPickDoesNotReplaceALaterOne() = runTest {
        val reads = LatestRead(this, StandardTestDispatcher(testScheduler))
        val opened = mutableListOf<String?>()
        val slow = CompletableDeferred<Unit>()

        // Even a read that can't be stopped, as a blocking one can't, mustn't hand over its file.
        reads.start({ withContext(NonCancellable) { slow.await() }; "first" }, { opened += it })
        advanceUntilIdle()
        reads.start({ "second" }, { opened += it })
        advanceUntilIdle()
        slow.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf<String?>("second"), opened)
    }

    @Test
    fun handsOverEachPickOnceItsReadIsDone() = runTest {
        val reads = LatestRead(this, StandardTestDispatcher(testScheduler))
        val opened = mutableListOf<String?>()

        reads.start({ "first" }, { opened += it })
        advanceUntilIdle()
        reads.start({ null }, { opened += it })
        advanceUntilIdle()

        assertEquals(listOf("first", null), opened)
    }
}
