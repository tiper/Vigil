package io.github.tiper.vigil.feature.motion

import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.MotionEvent
import kotlin.test.Test
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class MotionAlertHostTest {
    private val door = CameraId("door")
    private val porch = CameraId("porch")
    private val alert = MotionEvent("1", door, "Front door", Instant.fromEpochSeconds(1_800_000_000), jpeg = null)

    @Test
    fun staysAwayFromCamerasAlreadyOnScreen() {
        assertNull(alert.worthABanner(watching = setOf(door), inTheLog = false))
        assertNull(alert.worthABanner(watching = setOf(porch, door), inTheLog = false))
    }

    @Test
    fun tellsOfACameraOnAnotherPageOfTheWall() {
        assertSame(alert, alert.worthABanner(watching = setOf(porch), inTheLog = false))
        assertSame(alert, alert.worthABanner(watching = emptySet(), inTheLog = false))
    }

    @Test
    fun staysAwayFromTheLogThatListsIt() {
        assertNull(alert.worthABanner(watching = emptySet(), inTheLog = true))
    }
}
