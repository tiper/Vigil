package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.VideoFrame
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * How much a device's video decoder gets through, in 16×16 blocks a second, and how much of it the
 * views decoding every picture are using. What a phone says of its decoder is for one stream, but
 * the chip behind it is shared: a Redmi 7A's 244,800 blocks a second is one 1080p stream at 30.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class DecodeBudget(val capacity: Long) {
    private val taken = AtomicLong(0)

    /** Blocks a second in use now. */
    val used: Long get() = taken.load()

    /**
     * Whether what's in use is past what views that could do with keyframes may take: one that
     * has to show every picture came since, and those holding a share they were spared give it back.
     */
    val overSpent: Boolean get() = taken.load() > capacity * SPARE

    /** A share of it for a view that has to show every picture, room or not. */
    fun take(cost: Long): Share = Share(cost).also { taken.addAndFetch(cost) }

    /** A share for a view that would like to, if what's in use leaves room for it within [SPARE]; otherwise `null`. */
    fun spare(cost: Long): Share? {
        while (true) {
            val now = taken.load()
            if (now + cost > capacity * SPARE) return null
            if (taken.compareAndSet(now, now + cost)) return Share(cost)
        }
    }

    inner class Share internal constructor(private var cost: Long) {
        private var released = false

        /** The view's stream turned out to cost [cost]. */
        fun resize(cost: Long) {
            if (released) return
            taken.addAndFetch(cost - this.cost)
            this.cost = cost
        }

        fun release() {
            if (released) return
            released = true
            taken.addAndFetch(-cost)
        }
    }

    private companion object {
        /**
         * How much of the decoder views that could do with keyframes may take: what a device says
         * it manages is at its best, and its camera's encoder, when it is one, shares the chip.
         */
        const val SPARE = 0.75
    }
}

/**
 * Which of a stream's frames a view decodes. A [smooth] one decodes them all. One that isn't, a
 * grid tile, does too while its pictures are small, as the streams made for grids are. Of bigger
 * ones it decodes every frame while the budget for its codec, [budgetFor], has room for that and a
 * keyframe now and then otherwise, so that a weak phone still has decoding left for the rest of the
 * grid. It goes by the pictures that come, as a phone camera that can't make a smaller stream sends
 * grids its whole one. Not thread-safe: one per decoding loop.
 */
internal class FrameChoice(private val smooth: Boolean, private val budgetFor: (VideoCodec) -> DecodeBudget?) {
    constructor(smooth: Boolean, budget: DecodeBudget?) : this(smooth, { budget })

    enum class Next {
        Decode,
        Skip,

        /** There's room now: start again from the latest keyframe, as the frames since were skipped. */
        StartAgain,
    }

    private var codec: VideoCodec? = null

    /** What the stream's codec has to share, once there's a frame to tell. */
    private var budget: DecodeBudget? = null
    private val rate = FrameRate()
    private var fps: Int? = null
    private var blocks = 0L
    private var share: DecodeBudget.Share? = null

    /** The decoder failed decoding every frame: the device has less room than it says. */
    private var refused = false

    /** Whether every frame is decoded whatever the room. */
    private val always: Boolean get() = smooth || blocks in 1..SMALL_BLOCKS

    /** Whether every frame is decoded now. */
    val everyFrame: Boolean get() = always || share != null

    /** A decoder started for pictures [width] by [height]: a view that shows every one, room or not, takes its share now. */
    fun started(width: Int, height: Int) {
        val size = ((width + 15) / 16).toLong() * ((height + 15) / 16)
        // A share is for pictures of one size: others ask for theirs anew.
        if (size != blocks) close()
        blocks = size
        if (always && share == null) share = budget?.take(blocks * (fps ?: ASSUMED_FPS))
    }

    fun next(frame: VideoFrame): Next {
        if (frame.codec != codec) {
            codec = frame.codec
            budget = budgetFor(frame.codec)
        }
        val measured = rate.add(frame.timestamp)
        if (measured != null && measured != fps) {
            fps = measured
            if (blocks > 0) share?.resize(blocks * measured)
        }
        // Checked once a second, as the rate is measured: what was spared is taken back.
        if (measured != null && !always && budget?.overSpent == true) close()
        if (everyFrame) return Next.Decode
        // Asked once a second, as the rate is measured, rather than at the next keyframe, which
        // can be ten seconds off: the latest one is still at hand to start again from, unless
        // more frames have come since than the feed keeps, when it's the next one after all.
        val budget = budget
        if (measured != null && budget != null && !refused && blocks > 0) {
            share = budget.spare(blocks * measured)
            if (share != null) return Next.StartAgain
        }
        return if (frame.isKeyframe) Next.Decode else Next.Skip
    }

    /** The decoder failed. If it was decoding every frame by choice, that's over. */
    fun failed() {
        if (always || share == null) return
        refused = true
        close()
    }

    /** No decoder for now, until one is [started] again: its share goes back, and none is spared meanwhile. */
    fun stopped() {
        blocks = 0
        close()
    }

    fun close() {
        share?.release()
        share = null
    }

    private companion object {
        /** Until a stream is measured, what most cameras send at most. */
        const val ASSUMED_FPS = 30

        /** Pictures up to 960 by 540, in blocks, are small: even a weak phone decodes a few such streams at once. */
        const val SMALL_BLOCKS = 60L * 34
    }
}

/** Frames a second, from frames' 90 kHz timestamps, once a second of them has come. */
internal class FrameRate {
    private var first = -1L
    private var last = -1L
    private var count = 0

    /** Counts a frame at [timestamp]; the rate so far once there's a second of them, otherwise `null`. */
    fun add(timestamp: Long): Int? {
        if (first < 0 || timestamp < last) {
            first = timestamp
            count = 0
        }
        last = timestamp
        count++
        val span = timestamp - first
        if (span < CLOCK_RATE) return null
        return (((count - 1) * CLOCK_RATE + span / 2) / span).toInt().also {
            // Measured again over each second, as cameras change their rate with the light.
            first = timestamp
            count = 1
        }
    }

    private companion object {
        const val CLOCK_RATE = 90_000L
    }
}
