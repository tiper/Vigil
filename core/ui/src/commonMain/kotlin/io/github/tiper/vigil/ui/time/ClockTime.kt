package io.github.tiper.vigil.ui.time

import androidx.compose.runtime.Composable
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** Whether this device writes "20:05" rather than "8:05 PM". */
@Composable
expect fun uses24HourClock(): Boolean

/** The time alone for today, with the day before it for older moments, in the device's time zone. */
@OptIn(ExperimentalTime::class)
fun formatClockTime(at: Instant, is24Hour: Boolean, now: Instant = Clock.System.now(), timeZone: TimeZone = currentTimeZone()): String {
    val clock = formatTimeOfDay(at, is24Hour, timeZone = timeZone)
    return if (at.toLocalDateTime(timeZone).date == now.toLocalDateTime(timeZone).date) clock else "${formatDay(at)}, $clock"
}

/** "20:05" or "8:05 PM" in the device's time zone. [seconds] are for finding a moment, not for reading a list. */
@OptIn(ExperimentalTime::class)
fun formatTimeOfDay(at: Instant, is24Hour: Boolean, seconds: Boolean = false, timeZone: TimeZone = currentTimeZone()): String {
    val time = at.toLocalDateTime(timeZone)
    return formatTime(time.hour, time.minute, time.second.takeIf { seconds }, is24Hour)
}

/** The same, for a time of any day: [minute] counts from midnight. */
fun formatMinuteOfDay(minute: Int, is24Hour: Boolean): String = formatTime(minute / 60, minute % 60, second = null, is24Hour)

/** "06:00" or "6 AM", for a scale. */
fun formatHour(hour: Int, is24Hour: Boolean): String = formatMinuteOfDay(hour * 60, is24Hour).let { if (is24Hour) it else it.replace(":00", "") }

private fun formatTime(hour: Int, minute: Int, second: Int?, is24Hour: Boolean): String {
    val rest = listOfNotNull(minute, second).joinToString("") { ":${it.pad()}" }
    if (is24Hour) return "${hour.pad()}$rest"
    return "${(hour + 11) % 12 + 1}$rest ${if (hour < 12) "AM" else "PM"}"
}

/** The day of [at], the way this device writes dates: "4 Nov 2026", "Nov 4, 2026". */
@OptIn(ExperimentalTime::class)
expect fun formatDay(at: Instant): String

fun currentTimeZone(): TimeZone = runCatching { TimeZone.currentSystemDefault() }.getOrDefault(TimeZone.UTC)

private fun Int.pad() = toString().padStart(2, '0')

/** The time now, in minutes since midnight here. */
@OptIn(ExperimentalTime::class)
fun currentMinuteOfDay(): Int = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).let { it.hour * 60 + it.minute }
