package io.github.tiper.vigil.feature.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.Rotation
import io.github.tiper.vigil.ui.feed.Zoom
import kotlin.test.Test
import kotlin.test.assertEquals

class ShownAspectTest {
    @Test
    fun aQuarterTurnSwapsTheSides() {
        assertEquals(9f / 16f, shownAspect(16f / 9f, PictureOrientation(Rotation.Quarter)))
        assertEquals(9f / 16f, shownAspect(16f / 9f, PictureOrientation(Rotation.ThreeQuarters)))
    }

    @Test
    fun upsideDownKeepsThem() {
        assertEquals(16f / 9f, shownAspect(16f / 9f, PictureOrientation(Rotation.Half, mirrored = true)))
        assertEquals(16f / 9f, shownAspect(16f / 9f, null))
    }

    /** Zoomed in on a camera mounted sideways, turning the phone keeps the same spot in view. */
    @Test
    fun turningThePhoneKeepsTheSpot() {
        val aspect = shownAspect(16f / 9f, PictureOrientation(Rotation.Quarter))
        val zoom = Zoom(2f, Offset(300f, 0f)).resized(IntSize(2400, 1080), IntSize(1080, 2400), aspect)
        assertEquals(533.33f, zoom.offset.x, absoluteTolerance = 0.01f)
    }
}
