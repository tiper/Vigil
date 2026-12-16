package io.github.tiper.vigil.android.devicecamera

import kotlin.test.Test
import kotlin.test.assertEquals

class PicturePaceTest {
    /** How many of ten seconds' pictures get through, from a camera taking [taken] a second, each up to 3 ms off. */
    private fun through(rate: Int, taken: Int): Int {
        val pace = PicturePace(rate)
        return (0 until taken * 10).count { pace.takes(HOUR + it * 1_000_000_000L / taken + (it * 5 % 7 - 3) * 1_000_000L) }
    }

    @Test
    fun aFasterCamerasExtraPicturesAreLeftOut() {
        assertEquals(150.0, through(rate = 15, taken = 30).toDouble(), absoluteTolerance = 2.0)
        assertEquals(150.0, through(rate = 15, taken = 24).toDouble(), absoluteTolerance = 2.0)
        assertEquals(100.0, through(rate = 10, taken = 60).toDouble(), absoluteTolerance = 2.0)
    }

    @Test
    fun aCameraAtThatRateOrSlowerLosesNone() {
        assertEquals(150, through(rate = 15, taken = 15))
        assertEquals(100, through(rate = 15, taken = 10))
    }

    @Test
    fun aGapIsntMadeUpFor() {
        val pace = PicturePace(15)
        pace.takes(HOUR)
        val after = HOUR + 60_000_000_000L
        assertEquals(listOf(true, false, true, false), (0..3).map { pace.takes(after + it * 1_000_000_000L / 30) })
    }

    private companion object {
        const val HOUR = 3_600_000_000_000L
    }
}
