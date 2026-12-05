package io.github.tiper.vigil.data.local

import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.MotionSensitivity
import io.github.tiper.vigil.domain.model.MotionSettings
import io.github.tiper.vigil.domain.model.SoundSensitivity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json

class AlertSettingsEntityTest {
    @Test
    fun everyAlertSettingIsKept() {
        val alerts = MotionSettings(
            enabled = true,
            sensitivity = MotionSensitivity.High,
            ignored = setOf(3, 4),
            alertFor = setOf(Detection.Sound),
            clips = true,
            sound = SoundSensitivity.Low,
        )
        val stored = Json.encodeToString(CameraEntity.Motion.serializer(), alerts.toEntity())
        assertEquals(alerts, Json.decodeFromString(CameraEntity.Motion.serializer(), stored).toDomain())
    }
}
