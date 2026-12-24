package io.github.tiper.vigil.android.devicecamera

import java.net.Socket
import kotlin.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Connections still to show what they're here for. Each holds a thread while it's waited on, and
 * anything on the network can open them, so there's only so much room, and time, for them. When it's
 * full the oldest makes way: a viewer says who it is at once, so it's the idle ones that go.
 *
 * @param scope where each one's time is kept; those still waiting go when it's cancelled.
 * @param patience how long each may take in all, however little at a time it sends.
 */
internal class Newcomers(private val scope: CoroutineScope, private val patience: Duration) {
    /** The oldest first, each with what ends its time. */
    private val waiting = LinkedHashMap<Socket, Job>()

    @Synchronized
    fun add(socket: Socket) {
        if (waiting.size >= MAX_NEWCOMERS) turnAway(waiting.keys.first())
        val time = scope.launch { delay(patience) }
        waiting[socket] = time
        // Also when the scope is cancelled, which waits for that read to end.
        time.invokeOnCompletion { turnAway(socket) }
    }

    /** Stops counting [socket] as one, as it's welcome or gone; returns whether it still was one. */
    @Synchronized
    fun remove(socket: Socket): Boolean {
        val time = waiting.remove(socket) ?: return false
        time.cancel()
        return true
    }

    /** Closing the connection is what ends a read that waits on it. */
    @Synchronized
    private fun turnAway(socket: Socket) {
        if (remove(socket)) runCatching { socket.close() }
    }
}

/** More than arrive together in a home; on every port at once, few enough to leave the stream its threads. */
internal const val MAX_NEWCOMERS = 8
