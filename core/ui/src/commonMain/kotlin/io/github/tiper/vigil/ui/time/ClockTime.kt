package io.github.tiper.vigil.ui.time

import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** "08:05:09" for today, "2026-11-01 08:05:09" for older moments, in the device's time zone. */
@OptIn(ExperimentalTime::class)
fun formatClockTime(at: Instant, now: Instant = Clock.System.now(), timeZone: TimeZone = currentTimeZone()): String {
    val time = at.toLocalDateTime(timeZone)
    val clock = formatTimeOfDay(at, timeZone)
    return if (time.date == now.toLocalDateTime(timeZone).date) clock else "${time.date} $clock"
}

/** The same without the seconds, for what's only known to the minute. */
@OptIn(ExperimentalTime::class)
fun formatClockMinute(at: Instant, now: Instant = Clock.System.now(), timeZone: TimeZone = currentTimeZone()): String =
    formatClockTime(at, now, timeZone).substringBeforeLast(':')

/** "08:05:09" in the device's time zone. */
@OptIn(ExperimentalTime::class)
fun formatTimeOfDay(at: Instant, timeZone: TimeZone = currentTimeZone()): String {
    val time = at.toLocalDateTime(timeZone)
    return "${time.hour.pad()}:${time.minute.pad()}:${time.second.pad()}"
}

/** The day of [at], the way this device writes dates: "4 Nov 2026", "Nov 4, 2026". */
@OptIn(ExperimentalTime::class)
expect fun formatDay(at: Instant): String

fun currentTimeZone(): TimeZone = runCatching { TimeZone.currentSystemDefault() }.getOrDefault(TimeZone.UTC)

private fun Int.pad() = toString().padStart(2, '0')

/** The time now, in minutes since midnight here. */
@OptIn(ExperimentalTime::class)
fun currentMinuteOfDay(): Int = Clock.System.now().toLocalDateTime(TimeZone.currentSystemDefault()).let { it.hour * 60 + it.minute }
