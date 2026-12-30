package io.github.tiper.vigil.feature.recordings

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.FootageItem
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.model.FootageTimeline
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile

/** What to show of a camera's footage: the picture at [from], or everything from there on, [speed] times as fast as it happened. */
@OptIn(ExperimentalTime::class)
internal data class Playback(
    val from: Instant,
    val playing: Boolean,
    val speed: Int = 1,
    /** Tells one asked for apart from another asked for alike, which would otherwise pass for it and leave its player on. */
    val id: Long = 0,
)

/**
 * Plays footage as a live picture is played, so the same views show both.
 *
 * Still, it shows the picture at [Playback.from], if there is one, and waits. Playing, it goes on from there at the
 * pace things happened, through one segment after another and straight over the gaps between
 * them, until there's no more.
 *
 * @param timeline the footage as it is now, which grows and loses its oldest while this plays.
 * @param latest the footage as it is on disk, asked for what comes next as each segment ends: [timeline] may not have
 *   caught up yet with one that has only just begun.
 * @param onPosition told the moment each picture is from, as it's played; still, told [Playback.from] once reading got that far.
 * @param onSound given the sound that goes with the picture, at normal speed, or faster when it comes over
 *   [Pace.CAUGHT_UP_LATE] late, as it does once caught up with a recording still being made. A stall can make it late
 *   too, so whoever plays it decides whether it's heard.
 * @param onEnd told when playing ran out of footage.
 * @param onUnreadable told why a segment, or the rest of it, couldn't be read. Playing goes on with the next one.
 */
@OptIn(ExperimentalTime::class)
internal fun playFootage(
    playback: Playback,
    timeline: () -> FootageTimeline,
    read: (FootageSegment, Duration) -> Flow<FootageItem>,
    latest: suspend () -> FootageTimeline = { timeline() },
    onPosition: (Instant) -> Unit,
    onSound: (AudioChunk) -> Unit = {},
    onEnd: () -> Unit = {},
    onUnreadable: (Throwable) -> Unit = {},
    clock: TimeSource = TimeSource.Monotonic,
): Flow<CameraFeed> = flow {
    val from = playback.from
    var segment = timeline().let { now -> now.indexFrom(from)?.let { now.segments[it] } }
    val pace = Pace(playback.speed, clock)
    // Nothing was recorded at that moment, and showing what came later as if it were then would mislead.
    if (!playback.playing && segment != null && segment.start > from) awaitCancellation()
    // Only the first segment is entered at a moment: the ones after it play from their start, in step with what came before.
    var entering = true
    while (segment != null) {
        val playing = segment
        val offset = if (entering) (from - playing.start).coerceAtLeast(Duration.ZERO) else null
        var more = true
        // Still, whether the picture shown is the one of that moment, and not an earlier one: failing to read on changes nothing then.
        var reached = false
        read(playing, offset ?: Duration.ZERO).catch { if (!reached) onUnreadable(it) }.takeWhile { more }.collect { item ->
            if (!playback.playing && offset != null) reached = item.at >= offset
            if (offset != null && item.at <= offset) {
                // Video only makes sense from its keyframe on, so what leads up to the moment goes by at once.
                item.picture()?.let { emit(it) }
                if (playback.playing) onPosition(playing.start + offset)
            } else if (!playback.playing) {
                more = false
            } else {
                val late = pace.wait(item, playing.start + item.at)
                when (item) {
                    is FootageItem.Sound -> if (playback.speed == 1 || late > Pace.CAUGHT_UP_LATE) onSound(item.chunk)
                    else -> item.picture()?.let { emit(it) }
                }
                onPosition(playing.start + item.at)
            }
        }
        if (!playback.playing) {
            if (reached) onPosition(from)
            // The picture stays up for as long as anyone looks at it.
            awaitCancellation()
        }
        entering = false
        segment = latest().segments.firstOrNull { it.start > playing.start }
    }
    if (playback.playing) onEnd()
    awaitCancellation()
}

private fun FootageItem.picture(): CameraFeed? = when (this) {
    is FootageItem.Video -> CameraFeed.Video(frame)
    is FootageItem.Picture -> CameraFeed.Frame(jpeg)
    is FootageItem.Sound -> null
}

/**
 * Holds each piece back until it's due. Video goes by its own clock, which is steadier than when
 * its frames happened to arrive, for as long as the two agree.
 */
@OptIn(ExperimentalTime::class)
private class Pace(private val speed: Int, private val clock: TimeSource) {
    private var started: TimeMark? = null
    private var first = Instant.DISTANT_PAST
    private var videoAt = Instant.DISTANT_PAST
    private var videoClock = Long.MIN_VALUE

    /**
     * @param at when [item] happened.
     * @return how late [item] came, or how early it came as a negative. Faster than normal, coming later and later means
     *   playing has caught up with what's being written, and goes at the pace it's written.
     */
    suspend fun wait(item: FootageItem, at: Instant): Duration {
        val time = time(item, at)
        val mark = started
        val due = if (mark == null) Duration.ZERO else (time - first) / speed - mark.elapsedNow()
        // A camera that stalled, or wasn't being recorded for a while, left a hole that isn't worth sitting through.
        if (mark == null || due > LONGEST_WAIT) {
            started = clock.markNow()
            first = time
        } else if (due > Duration.ZERO) {
            delay(due)
        }
        return -due
    }

    private fun time(item: FootageItem, at: Instant): Instant {
        if (item !is FootageItem.Video) return at
        val byClock = videoAt + ((item.frame.timestamp - videoClock) / RTP_TICKS_PER_MS).milliseconds
        if (videoClock != Long.MIN_VALUE && (byClock - at).absoluteValue < MOST_DRIFT) return byClock
        videoClock = item.frame.timestamp
        videoAt = at
        return at
    }

    companion object {
        private val LONGEST_WAIT = 2.seconds
        private val MOST_DRIFT = 500.milliseconds

        /**
         * How late sound must come, playing faster than normal, to be passed on. Less can be no more than video going by
         * its own clock, which may be up to [MOST_DRIFT] ahead of the sound's and so holds it back up to that over the
         * speed, plus a wait that overshot or a slow read. Caught up, sound comes half a second later each second at 2×, and
         * three quarters at 4×, so it's heard about a second after catching up at 2×, and two thirds of one at 4×.
         */
        val CAUGHT_UP_LATE = MOST_DRIFT
        private const val RTP_TICKS_PER_MS = 90
    }
}
