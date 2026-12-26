package io.github.tiper.vigil.feature.cameras.list

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyHorizontalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class GridReorderRowTest {
    private var notSaved = {}

    /** Three tabs a, b and c, 100 wide, in a row 1000 wide with 10 at each end, read in [direction]. */
    private fun inRow(direction: LayoutDirection, test: (reorder: GridReorder, x: (Float) -> Float, advance: () -> Unit, placed: () -> Pair<String, Int>?) -> Unit) = runComposeUiTest {
        lateinit var reorder: GridReorder
        var placed: Pair<String, Int>? = null
        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides direction, LocalDensity provides Density(1f)) {
                val row = rememberLazyGridState()
                reorder = rememberGridReorder(row, DpOffset(10.dp, 0.dp), listOf("a", "b", "c"), place = { tab, to, onNotSaved -> placed = tab to to; notSaved = onNotSaved }, onHeld = {})
                LazyHorizontalGrid(GridCells.Fixed(1), Modifier.width(1000.dp).height(50.dp), row, contentPadding = PaddingValues(horizontal = 10.dp)) {
                    items(listOf("a", "b", "c"), key = { it }) { Box(Modifier.width(100.dp).fillMaxHeight()) }
                }
            }
        }
        waitForIdle()
        // Where the finger is on screen, from the left, this far from the row's start.
        val x = { fromStart: Float -> if (direction == LayoutDirection.Rtl) 1000f - fromStart else fromStart }
        test(reorder, x, { mainClock.autoAdvance = false; mainClock.advanceTimeByFrame(); mainClock.advanceTimeByFrame() }) { placed }
    }

    @Test
    fun theFirstTabIsAtTheRowsStartEitherWay() = LayoutDirection.entries.forEach { direction ->
        inRow(direction) { reorder, x, _, _ ->
            assertTrue(reorder.lift(Offset(x(60f), 25f)), "$direction")
            assertEquals("a", reorder.carried, "$direction")
        }
    }

    @Test
    fun aTabCarriedTowardsTheEndGoesThereEitherWay() = LayoutDirection.entries.forEach { direction ->
        inRow(direction) { reorder, x, advance, placed ->
            reorder.lift(Offset(x(60f), 25f))
            reorder.carry(Offset(x(280f), 25f))
            advance()
            reorder.drop()
            assertEquals("a" to 2, placed(), "$direction")
        }
    }

    @Test
    fun aTabWhosePlaceIsntSavedGoesBack() = inRow(LayoutDirection.Ltr) { reorder, x, advance, _ ->
        reorder.lift(Offset(x(60f), 25f))
        reorder.carry(Offset(x(280f), 25f))
        advance()
        reorder.drop()
        assertEquals(listOf("b", "c", "a"), reorder.order)
        notSaved()
        assertNull(reorder.order)
    }

    @Test
    fun aPlaceNotSavedLeavesTheNextOneBe() = inRow(LayoutDirection.Ltr) { reorder, x, advance, _ ->
        fun drag() {
            reorder.lift(Offset(x(60f), 25f))
            reorder.carry(Offset(x(280f), 25f))
            advance()
            reorder.drop()
        }
        drag()
        val firstNotSaved = notSaved
        drag()
        val shown = reorder.order
        assertNotNull(shown)
        firstNotSaved()
        assertEquals(shown, reorder.order)
        notSaved()
        assertNull(reorder.order)
    }
}
