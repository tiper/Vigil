package io.github.tiper.vigil.feature.viewer

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class ShowInTurnTest {
    @Test
    fun aRepeatIsShownOnceAndNothingElseIsCutShort() = runTest {
        val messages = Channel<String>(Channel.BUFFERED)
        val shown = mutableListOf<String>()
        val showing = launch {
            messages.receiveAsFlow().showInTurn {
                delay(4.seconds)
                shown += it
            }
        }
        listOf("tip", "not saved", "not saved", "not saved").forEach { messages.send(it) }
        advanceUntilIdle()
        assertEquals(listOf("tip", "not saved"), shown)

        // Failing again later is said again.
        messages.send("not saved")
        advanceUntilIdle()
        assertEquals(listOf("tip", "not saved", "not saved"), shown)
        showing.cancel()
    }
}
