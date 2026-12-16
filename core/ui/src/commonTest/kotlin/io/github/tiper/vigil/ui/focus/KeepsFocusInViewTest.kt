package io.github.tiper.vigil.ui.focus

import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KeepsFocusInViewTest {
    private val page = IntSize(400, 800)

    @Test
    fun aKeyboardOrATurnTakesRoom() {
        assertTrue(IntSize(400, 300).leavesLessThan(page))
        assertTrue(IntSize(800, 900).leavesLessThan(page))
    }

    @Test
    fun whatUnfoldsOnThePageDoesNot() {
        assertFalse(page.leavesLessThan(page))
        assertFalse(page.leavesLessThan(IntSize(400, 300)))
        assertFalse(page.leavesLessThan(IntSize.Zero))
    }
}
