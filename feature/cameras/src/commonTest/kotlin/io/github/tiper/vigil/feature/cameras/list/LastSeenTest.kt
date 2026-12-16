package io.github.tiper.vigil.feature.cameras.list

import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.MotionEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class LastSeenTest {
    private val now = Instant.fromEpochSeconds(1_800_000_000)

    private fun event(camera: String, hoursAgo: Int) =
        MotionEvent("$camera $hoursAgo", CameraId(camera), camera, now - hoursAgo.hours, jpeg = null)

    private fun seen(vararg events: MotionEvent) = lastSeen(events.toList(), now).mapKeys { it.key.value }.mapValues { it.value.id }

    @Test
    fun isEachCamerasNewest() {
        assertEquals(mapOf("door" to "door 1", "gate" to "gate 2"), seen(event("door", 1), event("gate", 2), event("door", 3)))
    }

    @Test
    fun leavesOutWhatItsTimeAloneWouldntPlace() {
        assertEquals(emptyMap(), seen(event("door", 13)))
    }
}
