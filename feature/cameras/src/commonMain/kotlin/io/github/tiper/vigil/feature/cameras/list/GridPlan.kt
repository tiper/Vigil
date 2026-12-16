package io.github.tiper.vigil.feature.cameras.list

import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.domain.model.GridLayout
import io.github.tiper.vigil.ui.window.LARGE_TEXT
import io.github.tiper.vigil.ui.window.SHORT_WINDOW

/** How the cameras are laid out: in these [cells], with those that are [wide][isWide] across the whole width. */
internal class GridPlan(val cells: GridCells, val isWide: (index: Int, count: Int) -> Boolean = { _, _ -> false })

/**
 * The plan for [layout] in a [window] that big. Left to itself, a phone gets the first camera
 * big and the rest in pairs, so that a home's worth of them is on screen at once.
 */
internal fun gridPlan(layout: GridLayout, window: DpSize, fontScale: Float = 1f): GridPlan {
    layout.columns?.let { return GridPlan(GridCells.Fixed(it)) }
    // A picture as wide as a phone on its side is taller than the screen, and the rail and the notch leave too little for two at their usual size.
    if (window.height < SHORT_WINDOW && window.width in PHONE_ON_ITS_SIDE) return GridPlan(GridCells.Fixed(2))
    if (window.width >= ROOM_FOR_TWO) return GridPlan(GridCells.Adaptive(minSize = 320.dp))
    // Half a phone is too narrow for a name in much bigger text.
    if (fontScale > LARGE_TEXT) return GridPlan(GridCells.Fixed(1))
    return GridPlan(GridCells.Fixed(2)) { index, count ->
        // The last one too where it would be left without a pair, rather than leave a hole.
        count <= 2 || index == 0 || (index == count - 1 && count % 2 == 0)
    }
}

private val PHONE_ON_ITS_SIDE = 560.dp..1000.dp

/** Two columns of 320 dp with the space around them, and a navigation rail. */
private val ROOM_FOR_TWO = 768.dp
