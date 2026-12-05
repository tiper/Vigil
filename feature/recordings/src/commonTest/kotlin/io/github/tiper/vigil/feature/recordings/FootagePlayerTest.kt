package io.github.tiper.vigil.feature.recordings

import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageItem
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.model.FootageTimeline
import io.github.tiper.vigil.video.VideoFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalTime::class, ExperimentalCoroutinesApi::class)
class FootagePlayerTest {
    private val epoch = Instant.fromEpochSeconds(1_800_000_000)

    /** A frame a second for [seconds], a keyframe every other second, each carrying its second as its timestamp. */
    private fun segment(from: Int, seconds: Int) = FootageSegment(CameraId("a"), epoch + from.seconds, (seconds - 1).seconds, 1)

    private val segments = listOf(segment(0, 10), segment(10, 10), segment(60, 4))

    /** As the repository reads: from the keyframe at or before the moment. */
    private fun read(segment: FootageSegment, from: Duration): Flow<FootageItem> {
        val first = (segment.start - epoch).inWholeSeconds.toInt()
        return (0..segment.duration.inWholeSeconds.toInt())
            .map { FootageItem.Video(it.seconds, VideoFrame(emptyList(), (first + it) * 90_000L, isKeyframe = it % 2 == 0)) }
            .asFlow()
            .dropWhile { it.at < (from.inWholeSeconds / 2 * 2).seconds }
    }

    private class Played {
        val seconds = mutableListOf<Int>()
        val positions = mutableListOf<Instant>()
        var ended = false
    }

    private fun TestScope.play(from: Int, playing: Boolean, speed: Int = 1, timeline: () -> FootageTimeline = { FootageTimeline(segments) }): Played {
        val played = Played()
        backgroundScope.launch {
            playFootage(
                Playback(epoch + from.seconds, playing, speed),
                timeline,
                ::read,
                onPosition = { played.positions += it },
                onEnd = { played.ended = true },
                clock = testScheduler.timeSource,
            ).collect { played.seconds += ((it as CameraFeed.Video).frame.timestamp / 90_000).toInt() }
        }
        runCurrent()
        return played
    }

    @Test
    fun stillItShowsThePictureAtThatMomentAndWaits() = runTest {
        val played = play(from = 5, playing = false)
        advanceTimeBy(30.seconds)
        assertEquals(listOf(4, 5), played.seconds, "the keyframe before it, then the frame itself")
        assertEquals(epoch + 5.seconds, played.positions.last())
        assertEquals(false, played.ended)
    }

    @Test
    fun playingGoesAtThePaceThingsHappened() = runTest {
        val played = play(from = 4, playing = true)
        assertEquals(listOf(4, 5), played.seconds, "the first frame after the moment is shown at once")
        advanceTimeBy(2_500.milliseconds)
        assertEquals(listOf(4, 5, 6, 7), played.seconds)
        assertEquals(epoch + 7.seconds, played.positions.last())
    }

    @Test
    fun fasterPlaysMoreInTheSameTime() = runTest {
        val played = play(from = 0, playing = true, speed = 4)
        advanceTimeBy(1_100.milliseconds)
        assertEquals((0..5).toList(), played.seconds)
    }

    @Test
    fun oneSegmentFollowsAnother() = runTest {
        val played = play(from = 8, playing = true)
        advanceTimeBy(3_500.milliseconds)
        assertEquals(listOf(8, 9, 10, 11, 12), played.seconds)
    }

    @Test
    fun gapsAreSkippedAndTheEndIsTold() = runTest {
        val played = play(from = 18, playing = true)
        assertEquals(listOf(18, 19, 60), played.seconds, "straight from 19 to the next footage, at 60")
        assertEquals(false, played.ended)
        advanceTimeBy(10.seconds)
        assertEquals(listOf(18, 19, 60, 61, 62, 63), played.seconds)
        assertTrue(played.ended)
    }

    @Test
    fun playingFromAMomentWithNoFootageStartsAtTheNext() = runTest {
        val played = play(from = 30, playing = true)
        assertEquals(listOf(60), played.seconds.take(1))
        assertEquals(epoch + 60.seconds, played.positions.first())
    }

    @Test
    fun stillThereIsNothingToShowOfAMomentWithNoFootage() = runTest {
        val played = play(from = 30, playing = false)
        assertEquals(emptyList(), played.seconds)
        assertEquals(emptyList(), played.positions)
    }

    @Test
    fun footageRecordedMeanwhileIsPlayedToo() = runTest {
        var now = segments.take(1)
        val played = play(from = 6, playing = true) { FootageTimeline(now) }
        now = segments.take(2)
        advanceTimeBy(5_500.milliseconds)
        assertEquals((6..12).toList(), played.seconds)
    }

    @Test
    fun pastTheEndThereIsNothingToShow() = runTest {
        val played = play(from = 500, playing = true)
        assertEquals(emptyList(), played.seconds)
        assertTrue(played.ended)
    }
}
