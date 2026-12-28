package io.github.tiper.vigil.ui.files

import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

private val writes = Mutex()

/**
 * Runs [write] once no other is running. Each write empties its file first, so two at once on the
 * same file, on a slow drive say, could leave the start of one followed by the end of the other.
 *
 * A write stuck on a stalled cloud provider or a dead network drive can't be stopped, so rather than
 * wait for it forever, this gives up after [WAIT] and says the file wasn't written.
 */
internal suspend fun oneWriteAtATime(write: suspend () -> Boolean): Boolean {
    var locked = false
    // Set straight after taking the lock, so a timeout that comes just then can't lose it.
    withTimeoutOrNull(WAIT) { writes.lock(); locked = true }
    if (!locked) return false
    return try {
        write()
    } finally {
        writes.unlock()
    }
}

/** Far longer than writing a camera list takes, even to a slow cloud drive. */
private val WAIT = 1.minutes
