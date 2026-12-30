package io.github.tiper.vigil.domain.model

import io.github.tiper.vigil.video.VideoFrame
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** When a camera is recorded without anyone asking each time. */
enum class RecordingMode {
    Off,

    /** From a little before motion is spotted until a little after it stops. Needs the camera's motion detection on. */
    Motion,
    Always,
}

/** Where recording can go on, for telling the user what to expect. */
enum class BackgroundRecording {
    /** For as long as the app runs, which is what closing its window ends. */
    WhileRunning,

    /** With the app closed too, once the user allows watching in the background. */
    WhenAllowed,

    /** Only with the app open: the system stops it otherwise. */
    Never,
}

/**
 * How much footage to keep, the oldest going first.
 *
 * @param maxDays `null` to keep it until [maxGigabytes] is reached.
 */
data class FootageRetention(val maxGigabytes: Int = 10, val maxDays: Int? = null) {
    companion object {
        val GIGABYTES = listOf(1, 5, 10, 25, 50, 100, 250)
        val DAYS = listOf(1, 3, 7, 14, 30, 90)
    }
}

/**
 * One stretch of a camera's footage, kept as one file.
 *
 * @param isRecording still being written, so it goes on growing from [end] until it's finished.
 */
@OptIn(ExperimentalTime::class)
data class FootageSegment(
    val cameraId: CameraId,
    val start: Instant,
    val duration: Duration,
    val bytes: Long,
    val isRecording: Boolean = false,
) {
    val end: Instant get() = start + duration
}

/** One piece of a [FootageSegment], [at] that long after its start. */
sealed interface FootageItem {
    val at: Duration

    class Video(override val at: Duration, val frame: VideoFrame) : FootageItem

    class Picture(override val at: Duration, val jpeg: ByteArray) : FootageItem

    class Sound(override val at: Duration, val chunk: AudioChunk) : FootageItem

    /** Whether playing can start here: video only makes sense from a keyframe. */
    val startsCleanly: Boolean
        get() = when (this) {
            is Video -> frame.isKeyframe
            is Picture -> true
            is Sound -> false
        }
}

/**
 * The segments of [segments] to delete for these limits to hold, oldest first.
 *
 * @param shortBy bytes to free on top of that, when the device itself is running out of room.
 */
@OptIn(ExperimentalTime::class)
fun FootageRetention.expired(segments: List<FootageSegment>, now: Instant, shortBy: Long = 0): List<FootageSegment> {
    val oldestFirst = segments.sortedBy { it.start }
    val tooOld = maxDays?.let { now - it.days }
    var excess = oldestFirst.sumOf { it.bytes } - maxGigabytes * BYTES_PER_GIGABYTE
    var needed = shortBy
    return oldestFirst.takeWhile { segment ->
        val goes = excess > 0 || needed > 0 || (tooOld != null && segment.end < tooOld)
        excess -= segment.bytes
        needed -= segment.bytes
        goes
    }
}

private const val BYTES_PER_GIGABYTE = 1_000_000_000L

/**
 * One camera's footage in order, for finding what to play at any moment.
 *
 * @param isUnreadable what was recorded couldn't be looked up, so having no [segments] doesn't mean there are none.
 */
@OptIn(ExperimentalTime::class)
class FootageTimeline(segments: List<FootageSegment>, val isUnreadable: Boolean = false) {
    val segments: List<FootageSegment> = segments.sortedBy { it.start }

    val start: Instant? get() = segments.firstOrNull()?.start
    val end: Instant? get() = segments.maxOfOrNull { it.end }

    /** The index of the segment to play at [time]: the one that covers it, or else the next one. */
    fun indexFrom(time: Instant): Int? = segments.indexOfFirst { it.end > time }.takeIf { it >= 0 }

    /** Whether there's footage of [time]. */
    operator fun contains(time: Instant): Boolean = indexFrom(time)?.let { segments[it].start <= time } == true

    /** The stretches of unbroken footage: segments that follow each other within [JOINED] count as one. */
    val stretches: List<ClosedRange<Instant>> by lazy {
        val joined = ArrayList<ClosedRange<Instant>>()
        for (segment in this.segments) {
            val last = joined.lastOrNull()
            if (last != null && segment.start - last.endInclusive <= JOINED) {
                joined[joined.lastIndex] = last.start..maxOf(last.endInclusive, segment.end)
            } else {
                joined += segment.start..segment.end
            }
        }
        joined
    }

    private companion object {
        val JOINED = 2.seconds
    }
}
