package io.github.tiper.vigil.feature.cameras.wall

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WallGridTest {
    @Test
    fun anUprightPhoneStacksAFewCameras() {
        assertEquals(1, wallGrid(4, 411f, 914f).columns)
        assertEquals(1, wallGrid(6, 411f, 914f).columns)
        assertEquals(2, wallGrid(9, 411f, 914f).columns)
    }

    @Test
    fun aWideScreenSpreadsThem() {
        assertEquals(2, wallGrid(4, 1920f, 1080f).columns)
        assertEquals(3, wallGrid(9, 1920f, 1080f).columns)
        assertEquals(3, wallGrid(6, 914f, 411f).columns)
    }

    @Test
    fun everythingFitsTheScreen() {
        for (count in 1..16) for ((width, height) in listOf(411f to 914f, 914f to 411f, 800f to 1280f)) {
            val grid = wallGrid(count, width, height)
            assertTrue(grid.cellWidth * grid.columns <= width + 0.1f && grid.cellHeight * grid.rows <= height + 0.1f, "$count on $width by $height")
        }
    }
}
