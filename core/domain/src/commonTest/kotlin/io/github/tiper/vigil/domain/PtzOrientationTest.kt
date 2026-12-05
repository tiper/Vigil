package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.domain.model.Rotation
import io.github.tiper.vigil.domain.usecase.toCamera
import kotlin.test.Test
import kotlin.test.assertEquals

class PtzOrientationTest {
    private val right = PtzVelocity(pan = 1f)

    @Test
    fun uprightPictureMovesAsPressed() {
        assertEquals(right, PictureOrientation().toCamera(right))
    }

    @Test
    fun quarterTurnMapsScreenRightToCameraUp() {
        // Turned clockwise, the top of the camera's picture is on the right of the screen.
        assertEquals(PtzVelocity(tilt = 1f), PictureOrientation(Rotation.Quarter).toCamera(right))
        assertEquals(PtzVelocity(pan = 1f), PictureOrientation(Rotation.Quarter).toCamera(PtzVelocity(tilt = -1f)))
    }

    @Test
    fun upsideDownReversesBoth() {
        assertEquals(PtzVelocity(pan = -1f, tilt = -1f), PictureOrientation(Rotation.Half).toCamera(PtzVelocity(1f, 1f)))
    }

    @Test
    fun mirrorReversesPanOnly() {
        assertEquals(PtzVelocity(pan = -1f, tilt = 1f), PictureOrientation(mirrored = true).toCamera(PtzVelocity(1f, 1f)))
    }

    @Test
    fun mirroredQuarterTurnUndoesTheMirrorFirst() {
        assertEquals(PtzVelocity(tilt = -1f), PictureOrientation(Rotation.Quarter, mirrored = true).toCamera(right))
    }
}
