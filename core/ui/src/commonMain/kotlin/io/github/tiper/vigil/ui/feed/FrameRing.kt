package io.github.tiper.vigil.ui.feed

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * A few bitmaps a camera's pictures are decoded into in turn, rather than a new one each.
 *
 * One is written over only once nothing can read it: a newer one is already on screen, so it won't be
 * shown again, and it isn't either of the last two drawn. Drawing only records a bitmap, and the
 * render thread may still be reading the one drawn before, until the frame after has gone to it.
 *
 * Pictures are given out and [shown] in the same order, the way a conflated flow passes them on.
 * The decoder and the main thread both use it, so each change swaps in a new [State] whole.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class FrameRing<T : Any>(private val size: Int = SIZE) {
    private class Slot<T>(val bitmap: T, val given: Long)

    private class State<T>(
        val slots: List<Slot<T>> = emptyList(),
        val given: Long = 0,
        val shown: Long = 0,
        val drawn: T? = null,
        val drawnBefore: T? = null,
    ) {
        fun free(slot: Slot<T>): Boolean = slot.given < shown && slot.bitmap !== drawn && slot.bitmap !== drawnBefore

        fun copy(slots: List<Slot<T>> = this.slots, given: Long = this.given, shown: Long = this.shown, drawn: T? = this.drawn, drawnBefore: T? = this.drawnBefore) =
            State(slots, given, shown, drawn, drawnBefore)
    }

    private val state = AtomicReference(State<T>())

    /** A bitmap nothing can be reading that [fits] the next picture, counted from now as given out; `null` if there's none. */
    fun take(fits: (T) -> Boolean): T? {
        while (true) {
            val old = state.load()
            val slot = old.slots.firstOrNull { old.free(it) && fits(it.bitmap) } ?: return null
            val given = old.given + 1
            val new = old.copy(slots = old.slots.map { if (it === slot) Slot(it.bitmap, given) else it }, given = given)
            if (state.compareAndSet(old, new)) return slot.bitmap
        }
    }

    /** A new [bitmap], given out, to be reused once it's done with. Room is made by letting free ones go. */
    fun add(bitmap: T) = change { old ->
        val kept = old.slots.toMutableList()
        while (kept.size >= size) kept.firstOrNull(old::free)?.let(kept::remove) ?: break
        old.copy(slots = kept + Slot(bitmap, old.given + 1), given = old.given + 1)
    }

    /** [bitmap] is on screen now, so none given out before it will be. Called in the order they were given. */
    fun shown(bitmap: T) = change { old ->
        val slot = old.slots.firstOrNull { it.bitmap === bitmap } ?: return@change old
        old.copy(shown = maxOf(old.shown, slot.given)).let { it.copy(slots = it.trimmed(size)) }
    }

    /** [bitmap] was just drawn, for the render thread to read. */
    fun drawn(bitmap: T) = change { old ->
        if (bitmap === old.drawn) old else old.copy(drawn = bitmap, drawnBefore = old.drawn).let { it.copy(slots = it.trimmed(size)) }
    }

    /** How many bitmaps it keeps, free or not. */
    fun kept(): Int = state.load().slots.size

    /**
     * The slots, less free ones while there are more than [most]: those added while none were free go
     * once they are. One free one stays, as a stream that steadily needs more than [most] would
     * otherwise let one go and make a new one every picture.
     */
    private fun State<T>.trimmed(most: Int): List<Slot<T>> {
        if (slots.size <= most) return slots
        val kept = slots.toMutableList()
        while (kept.size > most && kept.count(::free) > 1) kept.remove(kept.first(::free))
        return kept
    }

    private inline fun change(next: (State<T>) -> State<T>) {
        while (true) {
            val old = state.load()
            val new = next(old)
            if (new === old || state.compareAndSet(old, new)) return
        }
    }

    private companion object {
        /** On screen, the one before it still being read, one on its way, and one being written. */
        const val SIZE = 4
    }
}
