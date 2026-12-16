package io.github.tiper.vigil.ui.time

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.datetime.TimeZone

@OptIn(ExperimentalTime::class)
class ClockTimeTest {
    private val evening = Instant.parse("2026-11-04T20:05:09Z")

    @Test
    fun followsTheDevicesClock() {
        assertEquals("20:05", formatTimeOfDay(evening, is24Hour = true, timeZone = TimeZone.UTC))
        assertEquals("8:05 PM", formatTimeOfDay(evening, is24Hour = false, timeZone = TimeZone.UTC))
    }

    @Test
    fun showsSecondsWhereAsked() {
        assertEquals("20:05:09", formatTimeOfDay(evening, is24Hour = true, seconds = true, timeZone = TimeZone.UTC))
        assertEquals("8:05:09 PM", formatTimeOfDay(evening, is24Hour = false, seconds = true, timeZone = TimeZone.UTC))
    }

    @Test
    fun callsMidnightAndNoonTwelve() {
        assertEquals("12:00 AM", formatMinuteOfDay(0, is24Hour = false))
        assertEquals("12:30 PM", formatMinuteOfDay(12 * 60 + 30, is24Hour = false))
        assertEquals("00:00", formatMinuteOfDay(0, is24Hour = true))
        assertEquals("07:00", formatMinuteOfDay(7 * 60, is24Hour = true))
    }

    @Test
    fun namesHoursShortlyForAScale() {
        assertEquals("6 AM", formatHour(6, is24Hour = false))
        assertEquals("12 PM", formatHour(12, is24Hour = false))
        assertEquals("06:00", formatHour(6, is24Hour = true))
    }

    @Test
    fun saysTheDayOnlyWhenItIsNotToday() {
        assertEquals("20:05", formatClockTime(evening, is24Hour = true, now = Instant.parse("2026-11-04T23:00:00Z"), timeZone = TimeZone.UTC))
        val later = formatClockTime(evening, is24Hour = true, now = Instant.parse("2026-11-05T08:00:00Z"), timeZone = TimeZone.UTC)
        assertTrue(later.endsWith("20:05"), later)
        assertNotEquals("20:05", later)
    }
}
