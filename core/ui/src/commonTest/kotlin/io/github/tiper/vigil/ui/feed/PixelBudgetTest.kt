package io.github.tiper.vigil.ui.feed

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PixelBudgetTest {
    @Test
    fun allowsPicturesUpTo8K() {
        assertTrue(fitsPixelBudget(7680, 4320))
        assertTrue(fitsPixelBudget(4320, 7680))
        assertFalse(fitsPixelBudget(7680, 4321))
    }

    @Test
    fun refusesTheBiggestSizeAJpegCanClaim() {
        // 65535² overflows an Int.
        assertFalse(fitsPixelBudget(65535, 65535))
    }
}
