package io.github.tiper.vigil.feature.recordings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.datetime.TimeZone

@OptIn(ExperimentalTime::class)
class TimelineStripTest {
    @Test
    fun ticksFallOnWholeHoursOfLocalTime() {
        // 15:20 in Kolkata, half an hour off UTC's hours: the next tick is 16:00 there.
        val from = Instant.parse("2026-11-04T09:50:00Z")
        assertEquals(Instant.parse("2026-11-04T10:30:00Z"), firstTick(from, 1.hours, TimeZone.of("Asia/Kolkata")))
    }

    @Test
    fun ticksFollowSummerTime() {
        // 15:20 in Lisbon in summer: the next six-hour tick is 18:00 there, not UTC's 18:00.
        val from = Instant.parse("2026-07-04T14:20:00Z")
        assertEquals(Instant.parse("2026-07-04T17:00:00Z"), firstTick(from, 6.hours, TimeZone.of("Europe/Lisbon")))
    }

    @Test
    fun ticksAfterFromNotOnIt() {
        val from = Instant.parse("2026-11-04T10:15:00Z")
        assertEquals(Instant.parse("2026-11-04T10:30:00Z"), firstTick(from, 15.minutes, TimeZone.UTC))
    }
}
