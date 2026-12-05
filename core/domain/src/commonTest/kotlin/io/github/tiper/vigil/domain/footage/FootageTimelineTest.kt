package io.github.tiper.vigil.domain.footage

import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.model.FootageTimeline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class FootageTimelineTest {
    private fun at(second: Int) = Instant.fromEpochSeconds(1_800_000_000L + second)

    private fun segment(from: Int, to: Int) = FootageSegment(CameraId("a"), at(from), (to - from).seconds, 1)

    private val timeline = FootageTimeline(listOf(segment(300, 400), segment(0, 120), segment(120, 240)))

    @Test
    fun segmentsAreKeptInOrder() {
        assertEquals(listOf(at(0), at(120), at(300)), timeline.segments.map { it.start })
        assertEquals(at(0), timeline.start)
        assertEquals(at(400), timeline.end)
    }

    @Test
    fun aMomentIsPlayedFromTheSegmentThatCoversIt() {
        assertEquals(0, timeline.indexFrom(at(0)))
        assertEquals(0, timeline.indexFrom(at(119)))
        assertEquals(1, timeline.indexFrom(at(120)))
    }

    @Test
    fun aMomentWithNoFootageIsPlayedFromTheNextSegment() {
        assertEquals(2, timeline.indexFrom(at(250)))
        assertEquals(0, timeline.indexFrom(at(-50)))
        assertNull(timeline.indexFrom(at(400)))
    }

    @Test
    fun knowsWhereThereIsFootage() {
        assertTrue(at(10) in timeline)
        assertTrue(at(239) in timeline)
        assertFalse(at(250) in timeline)
        assertFalse(at(500) in timeline)
    }

    @Test
    fun segmentsThatFollowOnMakeOneStretch() {
        assertEquals(listOf(at(0)..at(240), at(300)..at(400)), timeline.stretches)
    }

    @Test
    fun anEmptyTimelineHasNothingToPlay() {
        val empty = FootageTimeline(emptyList())
        assertNull(empty.start)
        assertNull(empty.indexFrom(at(0)))
        assertEquals(emptyList(), empty.stretches)
    }
}
