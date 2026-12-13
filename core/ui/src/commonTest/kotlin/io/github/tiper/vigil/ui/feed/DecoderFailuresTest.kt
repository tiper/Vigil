package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class DecoderFailuresTest {
    @Test
    fun startsAgainAtOnceThenWaitsLongerEachTimeInARow() {
        val failures = DecoderFailures("test")
        val waits = List(8) { failures.failed(IllegalStateException("no decoder free")) }
        assertEquals(
            listOf(Duration.ZERO, 250.milliseconds, 500.milliseconds, 1.seconds, 2.seconds, 4.seconds, 8.seconds, 8.seconds),
            waits,
        )
    }

    @Test
    fun aPictureDecodedEndsTheRun() {
        val failures = DecoderFailures("test")
        repeat(3) { failures.failed(IllegalStateException()) }
        failures.decoded()
        assertEquals(Duration.ZERO, failures.failed(IllegalStateException()))
    }

    @Test
    fun saysSoInTheLogTheFirstTimesThenNowAndThen() {
        val failures = DecoderFailures("a 1920×1080 H264 stream")
        val said = (1..120).filter { n ->
            failures.failed(IllegalStateException("broken $n"))
            failures.decoded()
            Diagnostics.recent.lastOrNull()?.contains("broken $n") == true
        }
        assertEquals(listOf(1, 2, 3, 50, 100), said)
        assertTrue(Diagnostics.recent.last().let { "a 1920×1080 H264 stream" in it && "failed 100 times" in it })
    }
}
