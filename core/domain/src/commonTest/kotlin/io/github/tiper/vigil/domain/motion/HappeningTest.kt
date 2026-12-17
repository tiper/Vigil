package io.github.tiper.vigil.domain.motion

import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.MotionEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class HappeningTest {
    private val epoch = Instant.fromEpochSeconds(1_800_000_000)

    private fun event(camera: String, minute: Int, kind: Detection = Detection.Person) =
        MotionEvent("$camera$minute", CameraId(camera), camera, epoch + minute.minutes, jpeg = null, detection = kind)

    private fun ids(vararg events: MotionEvent) = happenings(events.toList()).map { group -> group.events.map { it.id } }

    @Test
    fun joinsWhatKeepsHappening() {
        assertEquals(listOf(listOf("door9", "door5", "door1")), ids(event("door", 9), event("door", 5), event("door", 1)))
    }

    @Test
    fun startsAnewAfterAQuietSpell() {
        assertEquals(listOf(listOf("door20"), listOf("door1")), ids(event("door", 20), event("door", 1)))
    }

    @Test
    fun keepsKindsApart() {
        assertEquals(listOf(listOf("door2"), listOf("door1")), ids(event("door", 2, Detection.Sound), event("door", 1)))
    }

    @Test
    fun anotherCameraInBetweenSplitsNothing() {
        assertEquals(listOf(listOf("door3", "door1"), listOf("gate2")), ids(event("door", 3), event("gate", 2), event("door", 1)))
    }
}
