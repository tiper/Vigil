package io.github.tiper.vigil.feature.cameras.list

import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.lazy.grid.LazyGridItemInfo
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import androidx.compose.ui.unit.toOffset
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.zIndex
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Carries a tile around [grid], from a long press until it's dropped. Tiles are keyed by what's
 * ordered. In a grid that's one row, scrolling sideways, they stay in it.
 */
@Stable
internal class GridReorder(
    private val grid: LazyGridState,
    private val scope: CoroutineScope,
    /** How close to the grid's edge the finger scrolls it, and the fastest it does, in pixels. */
    private val edge: Float,
    private val fastest: Float,
    /** The space around the tiles: where they are is measured from inside it, and the finger from outside. */
    private val padding: Offset,
    /** How far a finger strays while holding still, in pixels. */
    private val slop: Float,
    /** Read from right to left, where a row's tiles are measured from its right. */
    private val rtl: Boolean,
    private val tiles: State<List<String>>,
    private val onPlace: (String, Int, () -> Unit) -> Unit,
    private val onLift: () -> Unit,
    private val onSwap: () -> Unit,
    /** A tile was held and let go where it was, which asks what can be done with it. */
    private val onHeld: (String) -> Unit,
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
    private var from = Offset.Zero

    /** Where on the tile the finger is, as a fraction of it: tiles change size as they change places. */
    private var grip = Offset.Zero

    /** Moved far enough from where it was lifted to be on its way somewhere. */
    private var moved = false

    /** Where the [carried] tile is drawn, from the slot the grid gives it. */
    val offset: IntOffset
        get() = tile(carried)?.let { (pointer - it.held - it.offset.toOffset()).round() } ?: IntOffset.Zero

    fun lift(position: Offset): Boolean {
        val inside = fromStart(position) - padding
        val tile = grid.layoutInfo.visibleItemsInfo.firstOrNull { inside in it.rect && it.key in tiles.value } ?: return false
        carried = tile.key as String
        holding = true
        order = tiles.value
        pointer = inside
        from = inside
        moved = false
        grip = (inside - tile.offset.toOffset()).let { Offset(it.x / tile.size.width, it.y / tile.size.height) }
        onLift()
        return true
    }

    fun carry(position: Offset) {
        val inside = fromStart(position) - padding
        // A finger is never quite still.
        if (!moved && (inside - from).getDistance() < slop) return
        moved = true
        pointer = if (isRow) Offset(inside.x, from.y) else inside
    }

    /** Scrolls near the edges and moves tiles out of the way, for as long as a tile is held. */
    suspend fun follow() {
        while (holding) {
            withFrameNanos {}
            val at = if (isRow) pointer.x else pointer.y
            val length = grid.layoutInfo.viewportSize.let { if (isRow) it.width else it.height }
            val push = when {
                // Held for its menu, near an edge or not.
                !moved -> 0f
                at < edge -> at / edge - 1f
                at > length - edge -> (at - length + edge) / edge
                else -> 0f
            }
            if (push != 0f) grid.scrollBy(push.coerceIn(-1f, 1f) * fastest)
            swap()
        }
    }

    /** Puts the tile down, and places it if it ended up somewhere else than it started. */
    fun drop() {
        val id = carried ?: return
        val current = tiles.value
        val place = placeOf(id, order.orEmpty(), current)
        holding = false
        if (!moved || id !in current || place == current.indexOf(id)) {
            order = null
        } else {
            val placed = order
            // Not if another tile has been lifted since, which shows an order of its own.
            onPlace(id, place) { if (order === placed) order = null }
        }
        if (!moved) onHeld(id)
        scope.launch {
            tile(id)?.let { tile ->
                animate(Offset.VectorConverter, pointer, tile.offset.toOffset() + tile.held) { value, _ -> pointer = value }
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
        if (!moved) return
        // By the finger, not the tile's middle: that moves when the tile takes the size of its new place, and the two would swap back and forth.
        val other = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key != carried && pointer in it.rect } ?: return
        if (isRow && !passes(pointer.x, tile(carried)?.rect ?: return, other.rect)) return
        val tiles = order ?: return
        val from = tiles.indexOf(carried)
        val to = tiles.indexOf(other.key)
        if (from < 0 || to < 0) return
        // The grid otherwise follows the first tile wherever it's moved to, and jumps.
        grid.requestScrollToItem(grid.firstVisibleItemIndex, grid.firstVisibleItemScrollOffset)
        order = tiles.toMutableList().apply { add(to, removeAt(from)) }
        onSwap()
    }

    /** The finger as the grid measures its tiles: a row from its start, which reading right to left is its right. */
    private fun fromStart(position: Offset): Offset =
        if (isRow && rtl) Offset(grid.layoutInfo.viewportSize.width - position.x, position.y) else position

    private fun tile(key: String?): LazyGridItemInfo? = grid.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }

    private val isRow: Boolean get() = grid.layoutInfo.orientation == Orientation.Horizontal

    private val LazyGridItemInfo.held: Offset get() = Offset(grip.x * size.width, grip.y * size.height)

    private val LazyGridItemInfo.rect: Rect get() = Rect(offset.toOffset(), size.toSize())
}

/**
 * Lets [tiles] be carried around [grid]; `Modifier.reorderable` on the grid picks them up, and `carriedBy` goes on each.
 *
 * @param padding the space around the tiles, at the start and the top.
 * @param place puts a tile that was dropped somewhere else where it now is, or calls what it's given if it can't.
 * @param onHeld a tile was held and let go where it was, which asks what can be done with it.
 */
@Composable
internal fun rememberGridReorder(
    grid: LazyGridState,
    padding: DpOffset,
    tiles: List<String>,
    place: (String, Int, onNotSaved: () -> Unit) -> Unit,
    onHeld: (String) -> Unit,
): GridReorder {
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val currentTiles = rememberUpdatedState(tiles)
    val currentPlace by rememberUpdatedState(place)
    val currentOnHeld by rememberUpdatedState(onHeld)
    val reorder = remember(grid, scope, haptics, density, padding, rtl) {
        GridReorder(
            grid = grid,
            scope = scope,
            edge = with(density) { 72.dp.toPx() },
            fastest = with(density) { 12.dp.toPx() },
            padding = with(density) { Offset(padding.x.toPx(), padding.y.toPx()) },
            slop = with(density) { 12.dp.toPx() },
            rtl = rtl,
            tiles = currentTiles,
            onPlace = { tile, index, onNotSaved -> currentPlace(tile, index, onNotSaved) },
            onLift = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
            onSwap = { haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
            onHeld = { currentOnHeld(it) },
        )
    }
    LaunchedEffect(tiles) { reorder.settled() }
    LaunchedEffect(reorder.holding) { reorder.follow() }
    return reorder
}

/** On the tile that's [key]: where it's drawn while it's carried, and the others making room for it. */
internal fun LazyGridItemScope.carriedBy(reorder: GridReorder, key: String): Modifier = if (reorder.carried == key) {
    // An offset, since video views on iOS don't follow graphics layers.
    Modifier.zIndex(1f).offset { reorder.offset }.animateItem(placementSpec = null)
} else {
    Modifier.animateItem()
}

/** Where [id], carried to its place in [order], goes among the [tiles] there are by now: after the same one, as others may have come or gone. */
internal fun placeOf(id: String, order: List<String>, tiles: List<String>): Int {
    val others = tiles - id
    return others.indexOf(order.takeWhile { it != id }.lastOrNull { it in others }) + 1
}

/**
 * Whether a tile carried along a row to [x] should change places with [other]: only once it would
 * then be under the finger. Beside a wider one it otherwise changes back and forth.
 */
internal fun passes(x: Float, carried: Rect, other: Rect): Boolean =
    if (other.left > carried.left) x > other.right - carried.width else x < other.left + carried.width

/**
 * Picks tiles up with a long press. From there on it takes the finger before anything else does,
 * so the grid doesn't scroll and the tile doesn't count it as a tap.
 */
internal fun Modifier.reorderable(reorder: GridReorder): Modifier = pointerInput(reorder) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val held = awaitLongPressOrCancellation(down.id) ?: return@awaitEachGesture
        if (!reorder.lift(held.position)) return@awaitEachGesture
        var dropped = false
        try {
            while (!dropped) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == held.id } ?: break
                if (change.pressed) {
                    reorder.carry(change.position)
                } else {
                    reorder.drop()
                    dropped = true
                }
                change.consume()
            }
        } finally {
            if (!dropped) reorder.cancel()
        }
    }
}
