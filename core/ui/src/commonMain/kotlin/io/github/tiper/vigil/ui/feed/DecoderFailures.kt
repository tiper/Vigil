package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * A decoder's failures on [stream]: how long to wait before starting it again, and what's worth
 * saying in the log. A broken picture is put right by starting again from the latest keyframe;
 * a device with no decoder free fails again at once, so each failure in a row waits longer, up to 8 seconds.
 */
internal class DecoderFailures(private val stream: String) {
    private var total = 0
    private var inARow = 0
    private var failedAt = 0

    /**
     * Counts [error], on the picture [at] that many after the keyframe the decoder started from;
     * how long to wait before starting it again.
     */
    fun failed(error: Throwable, at: Int): Duration {
        failedAt = at
        total++
        inARow++
        // The first few, then now and then: a stream can fail on every frame for hours.
        if (total <= SAID_FIRST || total % SAID_EVERY == 0) {
            Diagnostics.note(
                "video",
                "The decoder for $stream failed ${if (total == 1) "once" else "$total times"}, " +
                    "$inARow in a row: ${error::class.simpleName}: ${error.message}",
            )
        }
        return if (inARow == 1) Duration.ZERO else (FIRST_WAIT * (1 shl (inARow - 2))).coerceAtMost(LONGEST_WAIT)
    }

    /**
     * The picture [at] that many after the keyframe went through. Starting again replays those
     * before the one that failed, so only one past it ends the run of failures.
     */
    fun decoded(at: Int) {
        if (at > failedAt) inARow = 0
    }

    private companion object {
        const val SAID_FIRST = 3
        const val SAID_EVERY = 50
        val FIRST_WAIT = 250.milliseconds
        val LONGEST_WAIT = 8000.milliseconds
    }
}
