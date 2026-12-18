package io.github.tiper.vigil.feature.cameras.list

import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.domain.model.GridLayout
import kotlin.test.Test
import kotlin.test.assertEquals

class GridPlanTest {
    private val phone = DpSize(411.dp, 891.dp)
    private val tablet = DpSize(1280.dp, 800.dp)

    private fun wide(count: Int, layout: GridLayout = GridLayout.Auto, window: DpSize = phone): List<Int> {
        val plan = gridPlan(layout, window)
        return (0..<count).filter { plan.isWide(it, count) }
    }

    @Test
    fun aPhoneLeavesNoHoles() {
        assertEquals(listOf(0), wide(1))
        assertEquals(listOf(0, 1), wide(2))
        assertEquals(listOf(0), wide(3))
        assertEquals(listOf(0, 3), wide(4))
        assertEquals(listOf(0), wide(5))
        assertEquals(listOf(0, 5), wide(6))
    }

    @Test
    fun bigTextGetsTheWholeWidth() {
        assertEquals(GridCells.Fixed(1), gridPlan(GridLayout.Auto, phone, fontScale = 2f).cells)
        assertEquals(GridCells.Fixed(2), gridPlan(GridLayout.Auto, phone, fontScale = 1.3f).cells)
    }

    @Test
    fun aTabletKeepsThemAllAlike() {
        assertEquals(emptyList(), wide(6, window = tablet))
    }

    @Test
    fun aPhoneOnItsSideHasNoneTallerThanTheScreen() {
        for (window in listOf(DpSize(700.dp, 360.dp), DpSize(874.dp, 402.dp))) {
            assertEquals(emptyList(), wide(6, window = window))
            assertEquals(GridCells.Fixed(2), gridPlan(GridLayout.Auto, window).cells)
        }
    }

    @Test
    fun halfATabletOrPhoneIsNoPhoneOnItsSide() {
        assertEquals(gridPlan(GridLayout.Auto, tablet).cells, gridPlan(GridLayout.Auto, DpSize(1280.dp, 390.dp)).cells)
        assertEquals(listOf(0), wide(5, window = DpSize(411.dp, 400.dp)))
    }

    @Test
    fun aChosenLayoutIsKeptTo() {
        assertEquals(emptyList(), wide(5, GridLayout.TwoByTwo))
    }
}
