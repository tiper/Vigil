package io.github.tiper.vigil.feature.viewer

import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.model.FootageTimeline
import io.github.tiper.vigil.domain.model.MotionEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.datetime.TimeZone

@OptIn(ExperimentalTime::class)
class CameraDayTest {
    private val door = CameraId("door")
    private val noon = Instant.parse("2026-11-04T12:00:00Z")

    private fun recorded(vararg segments: FootageSegment) = recordedOn(FootageTimeline(segments.toList()), noon, TimeZone.UTC)

    private fun event(id: String, at: String) = MotionEvent(id, door, "Front door", Instant.parse(at), jpeg = null)

    private fun segment(from: String, hours: Int) = FootageSegment(door, Instant.parse(from), hours.hours, bytes = 1)

    @Test
    fun leavesOutOtherDays() {
        val day = cameraDay(door, listOf(event("today", "2026-11-04T06:00:00Z"), event("yesterday", "2026-11-03T23:59:59Z")), noon, TimeZone.UTC)
        assertEquals(listOf("today"), day.happenings.map { it.latest.id })
        assertEquals(listOf(0.25f), day.marks)
    }

    @Test
    fun startsFootageFromTheNightBeforeAtMidnight() {
        assertEquals(listOf(0f..0.25f), recorded(segment("2026-11-03T22:00:00Z", 8)))
    }

    @Test
    fun leavesOutFootageOfOtherDays() {
        assertEquals(emptyList(), recorded(segment("2026-11-03T10:00:00Z", 2)))
    }

    @Test
    fun aRecordingGrowsByTheMinute() {
        val start = Instant.parse("2026-11-04T06:00:00Z")
        fun after(length: Duration) = recorded(FootageSegment(door, start, length, bytes = 1))
        assertEquals(after(10.minutes), after(10.minutes + 40.seconds))
        assertNotEquals(after(10.minutes), after(11.minutes))
    }

    /** The night the clocks go back has 25 hours: noon is past the middle of it. */
    @Test
    fun knowsDaysThatAreNot24HoursLong() {
        val lisbon = TimeZone.of("Europe/Lisbon")
        val at = Instant.parse("2026-10-25T12:00:00Z")
        val day = cameraDay(door, listOf(MotionEvent("1", door, "Front door", at, jpeg = null)), at, lisbon)
        assertEquals(listOf(13 / 25f), day.marks)
    }
}
