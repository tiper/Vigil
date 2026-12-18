package io.github.tiper.vigil.ui.feed

import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlinx.cinterop.ExperimentalForeignApi
import platform.darwin.DISPATCH_QUEUE_PRIORITY_HIGH
import platform.darwin.DISPATCH_TIME_NOW
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_global_queue
import platform.darwin.dispatch_get_main_queue
import platform.darwin.dispatch_semaphore_create
import platform.darwin.dispatch_semaphore_signal
import platform.darwin.dispatch_semaphore_wait
import platform.darwin.dispatch_time

/**
 * Something started off the main thread, as audio hardware can take a while to answer, or never does,
 * which mustn't stop the app. One that's given up on is [undo]ne once it does start, and nothing else
 * starts before that: it would still hold what the next one needs.
 *
 * [start] and [stop] are called on the main thread, where [onMain] runs what it's given.
 */
@OptIn(ExperimentalForeignApi::class, ExperimentalAtomicApi::class)
internal class SlowStart<T : Any>(
    private val timeoutNs: Long,
    private val undo: (T) -> Unit,
    private val inBackground: (() -> Unit) -> Unit = { dispatch_async(dispatch_get_global_queue(DISPATCH_QUEUE_PRIORITY_HIGH.toLong(), 0u), it) },
    private val onMain: (() -> Unit) -> Unit = { dispatch_async(dispatch_get_main_queue(), it) },
) {
    private class Attempt<T> {
        val done = dispatch_semaphore_create(0)
        var started: T? = null

        /** Settles whether [stop] gave up first or the start finished first, from either thread. */
        val state = AtomicInt(PENDING)
    }

    private var pending: Attempt<T>? = null

    val isPending: Boolean get() = pending != null

    /** Runs [begin] in the background; `false`, and doesn't, while another is still pending. */
    fun start(begin: () -> T?): Boolean {
        if (pending != null) return false
        val attempt = Attempt<T>()
        pending = attempt
        inBackground {
            attempt.started = begin()
            if (attempt.state.compareAndSet(PENDING, FINISHED)) {
                dispatch_semaphore_signal(attempt.done)
            } else {
                // Undone here rather than on the main thread, as it's the same slow hardware.
                attempt.started?.let(undo)
                onMain { pending = null }
            }
        }
        return true
    }

    /** What [begin] gave; `null` if it gave nothing, or didn't in time. */
    fun stop(): T? {
        val attempt = pending ?: return null
        // Already given up on: what it gives is for undo.
        if (attempt.state.load() == GIVEN_UP) return null
        val inTime = dispatch_semaphore_wait(attempt.done, dispatch_time(DISPATCH_TIME_NOW, timeoutNs)) == 0L
        // Finished just as the wait ran out: it's as good as in time.
        if (!inTime && attempt.state.compareAndSet(PENDING, GIVEN_UP)) return null
        pending = null
        return attempt.started
    }
}

private const val PENDING = 0
private const val FINISHED = 1
private const val GIVEN_UP = 2
