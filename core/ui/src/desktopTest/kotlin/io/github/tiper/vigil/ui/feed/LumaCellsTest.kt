package io.github.tiper.vigil.ui.feed

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class LumaCellsTest {
    @Test
    fun averagesEachCellAndLeavesOutPartOnes() {
        // 20 × 12: two whole cells across, one down; the rest is left out, as a JPEG's DC grid would.
        val width = 20
        val pixels = ByteArray(width * 12) { i -> (if (i % width < LUMA_CELL) 10 + i % 2 * 10 else 200).toByte() }
        val cells = LumaCells(width, 12)
        for (row in 0 until cells.height * LUMA_CELL) cells.addRow(row, pixels, row * width)

        val frame = cells.frame()

        assertEquals(2 to 1, frame.width to frame.height)
        assertContentEquals(intArrayOf(15, 200), frame.values)
    }

    @Test
    fun readsEveryOtherByteWhereThePixelsAreSpreadOut() {
        // Luma interleaved with something else, as some decoders lay it out.
        val pixels = ByteArray(2 * LUMA_CELL * LUMA_CELL) { if (it % 2 == 0) 0xF0.toByte() else 0 }
        val cells = LumaCells(LUMA_CELL, LUMA_CELL)
        for (row in 0 until LUMA_CELL) cells.addRow(row, pixels, row * 2 * LUMA_CELL, pixelStride = 2)

        assertContentEquals(intArrayOf(0xF0), cells.frame().values)
    }
}
