package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.MotionGrid
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.Rotation
import kotlin.test.Test
import kotlin.test.assertEquals

class MotionGridTest {
    private val last = MotionGrid.SIDE - 1

    @Test
    fun upright() = assertEquals(23, MotionGrid.cell(3, 2, PictureOrientation()))

    @Test
    fun theCameraTopLeftCornerTurnsWithThePicture() {
        // Turned a quarter clockwise, the camera's top left ends up top right.
        assertEquals(0, MotionGrid.cell(last, 0, PictureOrientation(Rotation.Quarter)))
        assertEquals(0, MotionGrid.cell(last, last, PictureOrientation(Rotation.Half)))
        assertEquals(0, MotionGrid.cell(0, last, PictureOrientation(Rotation.ThreeQuarters)))
    }

    @Test
    fun aQuarterTurnMovesAlongTheEdge() {
        // The camera's top right ends up bottom right.
        assertEquals(last, MotionGrid.cell(last, last, PictureOrientation(Rotation.Quarter)))
    }

    @Test
    fun mirroringSwapsSides() {
        assertEquals(last, MotionGrid.cell(0, 0, PictureOrientation(mirrored = true)))
        assertEquals(0, MotionGrid.cell(0, 0, PictureOrientation(Rotation.Quarter, mirrored = true)))
    }

    @Test
    fun everyCellIsReachedOnce() {
        Rotation.entries.forEach { rotation ->
            listOf(false, true).forEach { mirrored ->
                val turned = PictureOrientation(rotation, mirrored)
                val cells = (0..last).flatMap { row -> (0..last).map { MotionGrid.cell(it, row, turned) } }
                assertEquals((0 until 100).toList(), cells.sorted())
            }
        }
    }
}
