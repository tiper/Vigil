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
        // However its time ends: with the scope too, or a read that waits on it would keep that from ending.
        time.invokeOnCompletion { turnAway(socket) }
    }

    /** Stops counting [socket] as one, as it's welcome or gone; does nothing for one that isn't. */
    @Synchronized
    fun remove(socket: Socket) {
        waiting.remove(socket)?.cancel()
    }

    /** Closing the connection is what ends a read that waits on it. */
    @Synchronized
    private fun turnAway(socket: Socket) {
        if (socket !in waiting) return
        remove(socket)
        socket.close()
    }
}

/** More than arrive together in a home; on every port at once, few enough to leave the stream its threads. */
internal const val MAX_NEWCOMERS = 8
