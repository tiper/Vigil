package io.github.tiper.vigil.feature.cameras.wall

/** [rows] and [columns] of cells the shape of a picture, so that pictures touch and each name is on its own. */
internal data class WallGrid(val columns: Int, val rows: Int, val cellWidth: Float, val cellHeight: Float)

/** The grid that shows [count] pictures biggest on a screen [width] by [height]. */
internal fun wallGrid(count: Int, width: Float, height: Float): WallGrid =
    (1..count.coerceAtLeast(1)).map { columns ->
        val rows = (count.coerceAtLeast(1) + columns - 1) / columns
        val cell = minOf(width / columns, height / rows * PICTURE)
        WallGrid(columns, rows, cell, cell / PICTURE)
    }.maxBy { it.cellWidth }

private const val PICTURE = 16f / 9
