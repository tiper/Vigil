package io.github.tiper.vigil.ui.feed

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class IdleDrainTest {
    @Test
    fun keepsLookingWhileTheDecoderStillHasPictures() {
        val idle = IdleDrain()
        repeat(100) {
            assertTrue(idle.looking)
            idle.drained(found = true)
        }
        assertTrue(idle.looking)
    }

    @Test
    fun stopsLookingOnceThereIsNothingLeft() {
        val idle = IdleDrain()
        repeat(IdleDrain.LOOKS) {
            assertTrue(idle.looking)
            idle.drained(found = false)
        }
        assertFalse(idle.looking)
    }

    @Test
    fun aPictureFoundLateStartsTheCountAgain() {
        val idle = IdleDrain()
        repeat(IdleDrain.LOOKS - 1) { idle.drained(found = false) }
        idle.drained(found = true)
        repeat(IdleDrain.LOOKS - 1) { idle.drained(found = false) }
        assertTrue(idle.looking)
    }

    @Test
    fun looksAgainAfterTheNextFrame() {
        val idle = IdleDrain()
        repeat(IdleDrain.LOOKS) { idle.drained(found = false) }
        idle.frameCame()
        assertTrue(idle.looking)
    }
}
