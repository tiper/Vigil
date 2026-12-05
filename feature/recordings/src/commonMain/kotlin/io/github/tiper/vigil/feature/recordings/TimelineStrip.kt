package io.github.tiper.vigil.feature.recordings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.domain.model.FootageTimeline
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.feature.recordings.resources.Res
import io.github.tiper.vigil.feature.recordings.resources.timeline
import io.github.tiper.vigil.ui.time.currentTimeZone
import io.github.tiper.vigil.ui.time.formatDay
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.offsetAt
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource

/**
 * A stretch of time, [span] wide, with the moment on screen in the middle: where there's footage,
 * where motion was seen, and the hours along the bottom. Dragging moves time under the middle,
 * pinching or the mouse wheel shows more or less of it, and a tap goes to the moment tapped.
 *
 * @param position read while drawing, since it moves many times a second while playing.
 */
@OptIn(ExperimentalTime::class)
@Composable
internal fun TimelineStrip(
    footage: FootageTimeline,
    events: List<MotionEvent>,
    position: () -> Instant?,
    span: Duration,
    onScrub: (Instant) -> Unit,
    onScrubEnd: () -> Unit,
    onSeek: (Instant) -> Unit,
    onZoom: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val labels = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    val measurer = rememberTextMeasurer()
    val zone = currentTimeZone()
    val currentSpan by rememberUpdatedState(span)
    val currentPosition by rememberUpdatedState(position)
    val description = stringResource(Res.string.timeline)
    Canvas(
        modifier
            .semantics { contentDescription = description }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    var moved = 0f
                    var scrubbed = false
                    do {
                        val event = awaitPointerEvent()
                        val zoom = event.calculateZoom()
                        val pan = event.calculatePan().x
                        if (zoom != 1f) onZoom(zoom)
                        moved += abs(pan)
                        // A finger that only wobbles is a tap.
                        if (moved > viewConfiguration.touchSlop && pan != 0f) {
                            currentPosition()?.let { onScrub(it - currentSpan * (pan / size.width).toDouble()) }
                            scrubbed = true
                        }
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                    if (scrubbed) {
                        onScrubEnd()
                    } else {
                        currentPosition()?.let { onSeek(it + currentSpan * ((down.position.x - size.width / 2f) / size.width).toDouble()) }
                    }
                }
            }
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        if (event.type == PointerEventType.Scroll) {
                            val turned = event.changes.firstOrNull()?.scrollDelta?.y ?: 0f
                            if (turned != 0f) onZoom(if (turned > 0) 1 / WHEEL_ZOOM else WHEEL_ZOOM)
                        }
                    }
                }
            },
    ) {
        val now = position() ?: return@Canvas
        val from = now - span / 2
        val until = now + span / 2
        fun x(time: Instant) = (size.width * ((time - from) / span)).toFloat()

        val ticks = 18.dp.toPx()
        val bandTop = 14.dp.toPx()
        val band = Size(size.width, size.height - ticks - bandTop)
        drawRoundRect(colors.surfaceVariant, Offset(0f, bandTop), band, CornerRadius(4.dp.toPx()))
        for (stretch in footage.stretches) {
            if (stretch.endInclusive < from || stretch.start > until) continue
            val left = x(stretch.start).coerceAtLeast(0f)
            // Always wide enough to see, however much time is on screen.
            val right = x(stretch.endInclusive).coerceAtMost(size.width).coerceAtLeast(left + 1.dp.toPx())
            drawRect(colors.primary, Offset(left, bandTop), Size(right - left, band.height))
        }
        for (event in events) {
            if (event.at < from || event.at > until) continue
            drawCircle(colors.error, radius = 4.dp.toPx(), center = Offset(x(event.at), 6.dp.toPx()))
        }
        drawTicks(measurer, labels, zone, from, until, span, ::x, baseline = size.height - ticks)
        drawLine(colors.onSurface, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height - ticks), strokeWidth = 2.dp.toPx())
    }
}

/** Marks round times of day, as many as fit with their labels apart. */
@OptIn(ExperimentalTime::class)
private fun DrawScope.drawTicks(
    measurer: TextMeasurer,
    style: TextStyle,
    zone: TimeZone,
    from: Instant,
    until: Instant,
    span: Duration,
    x: (Instant) -> Float,
    baseline: Float,
) {
    val room = (size.width / 72.dp.toPx()).coerceAtLeast(1f)
    val step = STEPS.firstOrNull { it >= span / room.toDouble() } ?: STEPS.last()
    // Round in local time: 15:00 here, wherever midnight UTC falls.
    val offset = zone.offsetAt(from).totalSeconds.seconds
    val stepMs = step.inWholeMilliseconds
    var tick = Instant.fromEpochMilliseconds(((from + offset).toEpochMilliseconds() / stepMs + 1) * stepMs) - offset
    while (tick <= until) {
        val at = x(tick)
        drawLine(style.color, Offset(at, baseline), Offset(at, baseline + 4.dp.toPx()), strokeWidth = 1.dp.toPx())
        val local = tick.toLocalDateTime(zone)
        val text = when {
            local.hour == 0 && local.minute == 0 && local.second == 0 -> formatDay(tick)
            step < 1.minutes -> "${local.hour.pad()}:${local.minute.pad()}:${local.second.pad()}"
            else -> "${local.hour.pad()}:${local.minute.pad()}"
        }
        val measured = measurer.measure(text, style)
        val left = at - measured.size.width / 2
        if (left >= 0 && left + measured.size.width <= size.width) drawText(measured, topLeft = Offset(left, baseline + 5.dp.toPx()))
        tick += step
    }
}

private fun Int.pad() = toString().padStart(2, '0')

private val STEPS = listOf(10.seconds, 30.seconds, 1.minutes, 5.minutes, 15.minutes, 30.minutes, 1.hours, 3.hours, 6.hours, 12.hours, 1.days)

private const val WHEEL_ZOOM = 1.25f
