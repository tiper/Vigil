package io.github.tiper.vigil.feature.viewer

import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageTimeline
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.motion.Happening
import io.github.tiper.vigil.domain.motion.happenings
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime

/**
 * What a camera saw today.
 *
 * @param happenings newest first.
 * @param marks when each event was, as a fraction of the day.
 */
data class CameraDay(
    val happenings: List<Happening> = emptyList(),
    val marks: List<Float> = emptyList(),
)

/** The day [now] is in, of [camera]. */
@OptIn(ExperimentalTime::class)
internal fun cameraDay(camera: CameraId, events: List<MotionEvent>, now: Instant, zone: TimeZone): CameraDay {
    val (start, end) = dayOf(now, zone)
    val today = events.filter { it.cameraId == camera && it.at >= start && it.at < end }
    // Not over 24 hours, as days the clocks change aren't.
    return CameraDay(happenings(today), today.map { ((it.at - start) / (end - start)).toFloat() })
}

/** The stretches of the day [now] is in that have [footage], as fractions of it. To the minute, so that one being recorded doesn't change them every few seconds. */
@OptIn(ExperimentalTime::class)
internal fun recordedOn(footage: FootageTimeline, now: Instant, zone: TimeZone): List<ClosedRange<Float>> {
    val (start, end) = dayOf(now, zone)
    val minutes = (end - start).inWholeMinutes
    fun fraction(minute: Long) = (minute.toFloat() / minutes).coerceIn(0f, 1f)
    return footage.stretches.filter { it.endInclusive > start && it.start < end }.map {
        fraction((it.start - start).inWholeMinutes)..fraction((it.endInclusive - start).inWholeMinutes)
    }
}

/** When the day [now] is in starts, and when the next one does. */
@OptIn(ExperimentalTime::class)
internal fun dayOf(now: Instant, zone: TimeZone): Pair<Instant, Instant> {
    val date = now.toLocalDateTime(zone).date
    return date.atStartOfDayIn(zone) to date.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone)
}
