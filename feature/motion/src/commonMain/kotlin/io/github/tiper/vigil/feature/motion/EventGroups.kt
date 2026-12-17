package io.github.tiper.vigil.feature.motion

import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.motion.Happening
import io.github.tiper.vigil.domain.motion.happenings
import kotlin.time.Clock
import kotlin.time.ExperimentalTime
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime

/** One day's events, those that were one thing happening together, and how to name it. */
internal class EventDay(val date: LocalDate, val name: DayName, val happenings: List<Happening>)

internal enum class DayName { Today, Yesterday, Date }

/** Splits [events], newest first, into days in [timeZone]. */
@OptIn(ExperimentalTime::class)
internal fun groupByDay(events: List<MotionEvent>, timeZone: TimeZone, today: LocalDate = Clock.System.now().toLocalDateTime(timeZone).date): List<EventDay> =
    events.groupBy { it.at.toLocalDateTime(timeZone).date }.map { (date, events) ->
        val name = when (date) {
            today -> DayName.Today
            today.minus(DatePeriod(days = 1)) -> DayName.Yesterday
            else -> DayName.Date
        }
        EventDay(date, name, happenings(events))
    }
