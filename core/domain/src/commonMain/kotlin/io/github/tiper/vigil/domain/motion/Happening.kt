package io.github.tiper.vigil.domain.motion

import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.MotionEvent
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime

/**
 * Events that were one thing happening: someone working in the garden sets a camera off every
 * minute, and a list with a row for each hides everything else.
 *
 * @param events newest first; never empty.
 */
@OptIn(ExperimentalTime::class)
data class Happening(val events: List<MotionEvent>) {
    /** The one to show for all of them. */
    val latest: MotionEvent get() = events.first()
    val earliest: MotionEvent get() = events.last()
    val camera: CameraId get() = latest.cameraId
    val detection: Detection get() = latest.detection
}

/**
 * [events], newest first, as happenings: one camera seeing one kind of thing again within [gap].
 * Another camera's events in between don't split them, and each is placed by its latest event.
 */
@OptIn(ExperimentalTime::class)
fun happenings(events: List<MotionEvent>, gap: Duration = 5.minutes): List<Happening> {
    val groups = LinkedHashMap<Pair<CameraId, Detection>, MutableList<MotionEvent>>()
    val found = ArrayList<MutableList<MotionEvent>>()
    for (event in events) {
        val key = event.cameraId to event.detection
        val open = groups[key]
        if (open != null && open.last().at - event.at <= gap) open += event
        else mutableListOf(event).also {
            groups[key] = it
            found += it
        }
    }
    return found.map(::Happening)
}
