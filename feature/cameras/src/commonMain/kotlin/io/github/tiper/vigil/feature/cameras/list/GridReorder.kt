package io.github.tiper.vigil.feature.cameras.list

import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Carries a tile around [grid], from a long press until it's dropped. Tiles are keyed by camera. */
@Stable
internal class GridReorder(
    private val grid: LazyGridState,
    private val scope: CoroutineScope,
    /** How close to the grid's edge the finger scrolls it, and the fastest it does, in pixels. */
    private val edge: Float,
    private val fastest: Float,
    /** The space around the tiles: where they are is measured from inside it, and the finger from outside. */
    private val padding: Offset,
    private val onLift: () -> Unit,
    private val onSwap: () -> Unit,
) {
    /** The tile being carried, or settling into its place after being dropped. */
    var carried by mutableStateOf<String?>(null)
        private set

    /** Still in the hand, not yet dropped. */
    var holding by mutableStateOf(false)
        private set

    /** The order to show: the tiles as moved so far, until the saved order takes over. */
    var order by mutableStateOf<List<String>?>(null)
        private set

    private var pointer by mutableStateOf(Offset.Zero)
    private var grip = Offset.Zero

    /** Where the [carried] tile is drawn, from the slot the grid gives it. */
    val offset: IntOffset
        get() = tile(carried)?.let { (pointer - grip - it.offset.toOffset()).round() } ?: IntOffset.Zero

    fun lift(position: Offset, tiles: List<String>): Boolean {
        val inside = position - padding
        val tile = grid.layoutInfo.visibleItemsInfo.firstOrNull { inside in it.rect } ?: return false
        if (tiles.size < 2) return false
        carried = tile.key as String
        holding = true
        order = tiles
        pointer = inside
        grip = inside - tile.offset.toOffset()
        onLift()
        return true
    }

    fun carry(position: Offset) {
        pointer = position - padding
    }

    /** Scrolls near the edges and moves tiles out of the way, for as long as a tile is held. */
    suspend fun follow() {
        while (holding) {
            withFrameNanos {}
            val y = pointer.y
            val height = grid.layoutInfo.viewportSize.height
            val push = when {
                y < edge -> y / edge - 1f
                y > height - edge -> (y - height + edge) / edge
                else -> 0f
            }
            if (push != 0f) grid.scrollBy(push.coerceIn(-1f, 1f) * fastest)
            swap()
        }
    }

    /** Puts the tile down, and [place]s it if it ended up somewhere else than it started. */
    fun drop(tiles: List<String>, place: (String, Int) -> Unit) {
        val id = carried ?: return
        val moved = order
        holding = false
        if (moved == null || moved == tiles) order = null else place(id, moved.indexOf(id))
        scope.launch {
            tile(id)?.let { tile ->
                animate(Offset.VectorConverter, pointer, tile.offset.toOffset() + grip) { value, _ -> pointer = value }
            }
            if (carried == id) carried = null
        }
    }

    fun cancel() {
        holding = false
        carried = null
        order = null
    }

    /** The saved order has arrived. */
    fun settled() {
        if (!holding) order = null
    }

    private fun swap() {
        val carriedTile = tile(carried) ?: return
        val centre = pointer - grip + Offset(carriedTile.size.width / 2f, carriedTile.size.height / 2f)
        val other = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key != carried && centre in it.rect } ?: return
        val tiles = order ?: return
        val from = tiles.indexOf(carried)
        val to = tiles.indexOf(other.key)
        if (from < 0 || to < 0) return
        // The grid otherwise follows the first tile wherever it's moved to, and jumps.
        grid.requestScrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
        order = tiles.toMutableList().apply { add(to, removeAt(from)) }
        onSwap()
    }

    private fun tile(key: String?): LazyGridItemInfo? = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    private val LazyGridItemInfo.rect: Rect get() = Rect(offset.toOffset(), size.toSize())
}

/**
 * Picks tiles up with a long press. From there on it takes the finger before anything else does,
 * so the grid doesn't scroll and the tile doesn't count it as a tap.
 */
internal fun Modifier.reorderable(
    reorder: GridReorder,
    tiles: State<List<String>>,
    place: State<(String, Int) -> Unit>,
): Modifier = pointerInput(reorder) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
        if (!reorder.lift(held.position, tiles.value)) return@awaitEachGesture
        var dropped = false
        try {
            while (!dropped) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == held.id } ?: break
                if (change.pressed) {
                    reorder.carry(change.position)
                } else {
                    reorder.drop(tiles.value, place.value)
                    dropped = true
                }
                change.consume()
            }
        } finally {
            if (!dropped) reorder.cancel()
        }
    }
}
