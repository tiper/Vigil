package io.github.tiper.vigil.feature.motion

import androidx.compose.runtime.Composable
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.feature.motion.resources.Res
import io.github.tiper.vigil.feature.motion.resources.alert_animal
import io.github.tiper.vigil.feature.motion.resources.alert_line
import io.github.tiper.vigil.feature.motion.resources.alert_motion
import io.github.tiper.vigil.feature.motion.resources.alert_person
import io.github.tiper.vigil.feature.motion.resources.alert_sound
import io.github.tiper.vigil.feature.motion.resources.alert_vehicle
import io.github.tiper.vigil.feature.motion.resources.detection_animal
import io.github.tiper.vigil.feature.motion.resources.detection_line
import io.github.tiper.vigil.feature.motion.resources.detection_motion
import io.github.tiper.vigil.feature.motion.resources.detection_person
import io.github.tiper.vigil.feature.motion.resources.detection_sound
import io.github.tiper.vigil.feature.motion.resources.detection_vehicle
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

/** The kind by itself, to filter by. */
@Composable
internal fun Detection.label(): String = stringResource(
    when (this) {
        Detection.Person -> Res.string.detection_person
        Detection.Vehicle -> Res.string.detection_vehicle
        Detection.Animal -> Res.string.detection_animal
        Detection.Line -> Res.string.detection_line
        Detection.Sound -> Res.string.detection_sound
        Detection.Motion -> Res.string.detection_motion
    },
)

private val Detection.seenAt: StringResource
    get() = when (this) {
        Detection.Person -> Res.string.alert_person
        Detection.Vehicle -> Res.string.alert_vehicle
        Detection.Animal -> Res.string.alert_animal
        Detection.Line -> Res.string.alert_line
        Detection.Sound -> Res.string.alert_sound
        Detection.Motion -> Res.string.alert_motion
    }

/** What was seen and where, as in "Person at Garage". */
@Composable
internal fun MotionEvent.headline(): String = stringResource(detection.seenAt, cameraName)

/** [headline], for a notification. */
suspend fun MotionEvent.title(): String = getString(detection.seenAt, cameraName)
