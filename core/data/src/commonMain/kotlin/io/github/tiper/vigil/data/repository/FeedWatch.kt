package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.remote.CameraHttpException
import io.github.tiper.vigil.data.remote.CameraReplyTooLargeException
import io.github.tiper.vigil.data.remote.CameraUnreachableException
import io.github.tiper.vigil.domain.diagnostics.FeedEvent
import io.github.tiper.vigil.domain.diagnostics.FeedJournal
import io.github.tiper.vigil.domain.diagnostics.cause
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.rtsp.RtspException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ComparableTimeMark
import kotlin.time.TimeSource

/**
 * Turns one connection's attempts, pictures and failures into the few [FeedEvent]s worth keeping:
 * the first try, each first picture, each failure, each stop, and each gap in the pictures a viewer
 * would notice. Retries after a failure say nothing until they fail or play; a gap is one once it's
 * [GAP] longer than the [cadence] the source sends pictures at anyway, as a snapshot camera does.
 *
 * Not thread-safe: one connection's loop calls it.
 */
internal class FeedWatch(
    private val feed: String,
    private val cadence: Duration = Duration.ZERO,
    private val clock: TimeSource.WithComparableMarks = TimeSource.Monotonic,
    private val record: (FeedEvent) -> Unit = FeedJournal.shared::record,
) {
    private var attempts = 0
    private lateinit var attemptStarted: ComparableTimeMark
    private var playing: Playing? = null

    private class Playing(val since: ComparableTimeMark) {
        var lastPicture = since
    }

    fun connecting() {
        if (attempts == 0) record(FeedEvent.Connecting(feed))
        attempts++
        attemptStarted = clock.markNow()
    }

    fun picture() {
        val playing = playing
        if (playing == null) {
            record(FeedEvent.Connected(feed, attemptStarted.elapsedNow(), attempts))
            this.playing = Playing(clock.markNow())
            return
        }
        // One clock read a picture: this runs for every frame.
        val now = clock.markNow()
        val gap = now - playing.lastPicture
        if (gap >= cadence + GAP) record(FeedEvent.Stalled(feed, gap))
        playing.lastPicture = now
    }

    /** The connection ended with [failure], thrown as [error], or with none when the camera closed it. */
    fun failed(failure: FeedFailure, error: Throwable?) {
        val cause = error?.described() ?: "closed"
        val stopped = playing
        if (stopped == null) {
            record(FeedEvent.Failed(feed, failure, cause))
            return
        }
        record(FeedEvent.Stopped(feed, failure, cause, stopped.since.elapsedNow(), stopped.lastPicture.elapsedNow()))
        playing = null
        // The next try is a new start, said as one.
        attempts = 0
    }

    /** Nobody watches any more: the connection is let go. */
    fun closed() = record(FeedEvent.Closed(feed))

    /**
     * The release build renames Vigil's own exceptions, so they're named by what they are; a
     * platform's keep their names. None by its message, which can hold an address.
     */
    private fun Throwable.described(): String = when (this) {
        is RtspException -> "RTSP"
        is CameraHttpException -> "HTTP $status"
        is CameraReplyTooLargeException -> "over $limit bytes"
        is CameraUnreachableException -> cause?.described() ?: "unreachable"
        is DefaultCameraFeedRepository.NetworkMoved -> "another network"
        else -> cause(this)
    }

    companion object {
        /** Pictures this much later than the source's own cadence are a stall a viewer would notice. */
        val GAP: Duration = 2.seconds
    }
}
