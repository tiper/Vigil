package io.github.tiper.vigil.ui.motion

import androidx.compose.runtime.Composable
import io.github.tiper.vigil.core.ui.resources.Res
import io.github.tiper.vigil.core.ui.resources.detection_animal
import io.github.tiper.vigil.core.ui.resources.detection_line
import io.github.tiper.vigil.core.ui.resources.detection_motion
import io.github.tiper.vigil.core.ui.resources.detection_person
import io.github.tiper.vigil.core.ui.resources.detection_sound
import io.github.tiper.vigil.core.ui.resources.detection_vehicle
import io.github.tiper.vigil.core.ui.resources.happened_at
import io.github.tiper.vigil.core.ui.resources.happened_between
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.motion.Happening
import io.github.tiper.vigil.ui.time.formatTimeOfDay
import io.github.tiper.vigil.ui.time.uses24HourClock
import kotlin.time.ExperimentalTime
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

/** What was seen, by itself: "Person". */
@Composable
fun Detection.label(): String = stringResource(
    when (this) {
        Detection.Person -> Res.string.detection_person
        Detection.Vehicle -> Res.string.detection_vehicle
        Detection.Animal -> Res.string.detection_animal
        Detection.Line -> Res.string.detection_line
        Detection.Sound -> Res.string.detection_sound
        Detection.Motion -> Res.string.detection_motion
    },
)

/** When it happened: "8:13 PM", or "3 times, 8:13 PM to 8:21 PM". */
@OptIn(ExperimentalTime::class)
@Composable
fun Happening.times(): String {
    val is24Hour = uses24HourClock()
    val last = formatTimeOfDay(latest.at, is24Hour)
    if (events.size == 1) return last
    val first = formatTimeOfDay(earliest.at, is24Hour)
    return if (first == last) pluralStringResource(Res.plurals.happened_at, events.size, events.size, last)
    else pluralStringResource(Res.plurals.happened_between, events.size, events.size, first, last)
}
