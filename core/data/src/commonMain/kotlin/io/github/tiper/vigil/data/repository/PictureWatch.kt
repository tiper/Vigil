package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.domain.model.StreamSource
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Whether one connection's pictures keep coming. A camera whose encoder hung, or a network that
 * went away without a word, can leave a connection open with nothing on it, and its last picture
 * would pass for live: [RtspClient][io.github.tiper.vigil.rtsp.RtspClient] gives up only after 10
 * seconds of silence, or 20 while sound or keep-alives still come. This says so after [STALL],
 * and ends the connection after [DROP], which is still past a VPN rebuilding its tunnel.
 *
 * A snapshot camera is stalled only past its own interval, and isn't dropped: each picture is a
 * request of its own, with its own timeout.
 */
internal class PictureWatch(source: StreamSource) {
    private val stallAfter = (source as? StreamSource.Snapshot)?.let { it.refreshInterval + STALL } ?: STALL
    private val dropAfter = if (source is StreamSource.Snapshot) Duration.INFINITE else DROP
    private val pictures = Channel<Unit>(Channel.CONFLATED)

    /** Whether pictures are coming now: one came, and not too long ago. */
    @Volatile
    var moving = false
        private set

    fun came() {
        moving = true
        pictures.trySend(Unit)
    }

    /**
     * Watches from the first picture on, until cancelled: before it, connecting has timeouts of
     * its own. Tells [onStall] when pictures stop; fails with [Stalled] when they don't start again.
     */
    suspend fun watch(onStall: suspend () -> Unit): Nothing {
        pictures.receive()
        while (true) {
            if (withTimeoutOrNull(stallAfter) { pictures.receive() } != null) continue
            moving = false
            onStall()
            withTimeoutOrNull(dropAfter - stallAfter) { pictures.receive() } ?: throw Stalled(dropAfter)
        }
    }

    class Stalled(after: Duration) : Exception("No picture for $after")

    companion object {
        /** No picture for this long, and it's said: past the gap of a camera at a frame a second, or a burst of lost Wi-Fi. */
        val STALL: Duration = 2500.milliseconds

        /** No picture for this long, and the connection is given up for a new one. */
        val DROP: Duration = 6.seconds
    }
}
