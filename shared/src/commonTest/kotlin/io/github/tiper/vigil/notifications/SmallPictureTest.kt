package io.github.tiper.vigil.notifications

import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.MotionEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

@OptIn(ExperimentalTime::class)
class SmallPictureTest {
    private val event = MotionEvent(id = "1", cameraId = CameraId("garden"), cameraName = "Garden", at = Instant.fromEpochSeconds(0), jpeg = null)

    private val smallPicture = SmallPicture()

    @Test
    fun vigilInFrontSaysItItself() {
        assertFalse(smallPicture.worthNotifying(event, inFront = true))
        assertTrue(smallPicture.worthNotifying(event, inFront = false))
    }

    @Test
    fun aSmallWindowLeavesItToNotifications() {
        smallPicture.report(CameraId("door"), isSmall = true)
        assertTrue(smallPicture.worthNotifying(event, inFront = true))
    }

    @Test
    fun oneThatLeavesLateDoesNotTakeTheNextOneAway() {
        smallPicture.report(CameraId("door"), isSmall = true)
        smallPicture.report(CameraId("garden"), isSmall = true)
        smallPicture.report(CameraId("door"), isSmall = false)
        assertEquals(CameraId("garden"), smallPicture.camera.value)
    }

    @Test
    fun aSmallWindowNobodySeesQuietensNothing() {
        smallPicture.report(CameraId("garden"), isSmall = true)
        assertTrue(smallPicture.worthNotifying(event, inFront = false, onScreen = false))
    }

    @Test
    fun theCameraInTheSmallWindowIsAlreadyInSight() {
        smallPicture.report(CameraId("garden"), isSmall = true)
        assertFalse(smallPicture.worthNotifying(event, inFront = true))
        assertFalse(smallPicture.worthNotifying(event, inFront = false))
    }
}
