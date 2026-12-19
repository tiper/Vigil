package io.github.tiper.vigil.feature.cameras.list

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GridReorderTest {
    private fun tab(left: Float, width: Float) = Rect(Offset(left, 0f), Size(width, 48f))

    @Test
    fun aTileGoesAfterTheOneItWasDroppedAfter() {
        assertEquals(0, placeOf("c", order = listOf("c", "a", "b"), tiles = listOf("a", "b", "c")))
        assertEquals(2, placeOf("a", order = listOf("b", "c", "a"), tiles = listOf("a", "b", "c")))
    }

    @Test
    fun tilesThatCameAndWentMeanwhileDontPutItElsewhere() {
        // "new" came while "a" was carried to after "b".
        assertEquals(2, placeOf("a", order = listOf("b", "a", "c"), tiles = listOf("a", "new", "b", "c")))
        // "b", which it was dropped after, went.
        assertEquals(1, placeOf("a", order = listOf("c", "b", "a"), tiles = listOf("a", "c")))
    }

    @Test
    fun aNarrowTabPassesAWideOneOnceItWouldBeUnderTheFinger() {
        val narrow = tab(0f, 40f)
        val wide = tab(40f, 200f)
        assertFalse(passes(60f, narrow, wide))
        assertTrue(passes(210f, narrow, wide))
        // Where it then is, the finger doesn't send it back.
        assertFalse(passes(210f, tab(200f, 40f), tab(0f, 200f)))
    }

    @Test
    fun itPassesTheOtherWayToo() {
        val wide = tab(0f, 200f)
        assertFalse(passes(150f, tab(200f, 40f), wide))
        assertTrue(passes(30f, tab(200f, 40f), wide))
    }

    @Test
    fun aWideTabPassesANarrowOneAtOnce() {
        assertTrue(passes(201f, tab(0f, 200f), tab(200f, 40f)))
    }
}
