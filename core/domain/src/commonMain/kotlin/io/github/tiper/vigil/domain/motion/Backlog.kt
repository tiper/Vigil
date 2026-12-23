package io.github.tiper.vigil.domain.motion

import io.github.tiper.vigil.video.VideoFrame

/**
 * The latest pieces of a stream, always from one that [startsCleanly]: nothing plays without a
 * keyframe. However big the pieces are, they take [MAX_BYTES] at most: past that, the oldest go,
 * up to the next piece playing can start from.
 *
 * @param footprint about how much memory a piece takes, in bytes.
 */
internal class Backlog<T>(private val startsCleanly: (T) -> Boolean, private val footprint: (T) -> Long) {
    private val kept = ArrayDeque<T>()
    private var bytes = 0L

    val pieces: List<T> get() = kept

    fun add(piece: T) {
        if (kept.isEmpty() && !startsCleanly(piece)) return
        kept.addLast(piece)
        bytes += footprint(piece)
        while (bytes > MAX_BYTES) dropFirst((1..kept.lastIndex).firstOrNull { startsCleanly(kept[it]) } ?: kept.size)
    }

    fun dropFirst(count: Int) = repeat(count) { bytes -= footprint(kept.removeFirst()) }

    fun clear() = dropFirst(kept.size)

    companion object {
        /**
         * Half a minute of a 4K camera at 16 Mbit/s, where a few seconds and two gaps between
         * keyframes are the most a normal one needs. Old phones give the whole app two to four
         * times this.
         */
        const val MAX_BYTES = 64L * 1024 * 1024

        /** What a piece takes besides its data, so that a flood of tiny ones counts too. */
        const val PIECE_BYTES = 256L

        /** The same for each NAL unit in a frame. */
        const val NAL_BYTES = 32L
    }
}

internal val VideoFrame.footprint: Long get() = Backlog.PIECE_BYTES + nals.sumOf { it.size + Backlog.NAL_BYTES }
