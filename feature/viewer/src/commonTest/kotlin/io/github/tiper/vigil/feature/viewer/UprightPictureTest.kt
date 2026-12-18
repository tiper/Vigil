package io.github.tiper.vigil.feature.viewer

import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals

class UprightPictureTest {
    @Test
    fun isAsWideAsTheScreen() {
        assertEquals(IntSize(1600, 900), uprightPicture(IntSize(1600, 3000), aspect = 16f / 9f))
    }

    /** A squarer picture on a squarer screen would otherwise push what goes below it off the end. */
    @Test
    fun leavesRoomForWhatGoesBelow() {
        assertEquals(IntSize(1000, 600), uprightPicture(IntSize(1000, 1000), aspect = 1f))
    }

    @Test
    fun partOfAPixelGetsAWholeOne() {
        assertEquals(IntSize(1080, 608), uprightPicture(IntSize(1080, 2400), aspect = 16f / 9f))
        assertEquals(IntSize(1000, 564), uprightPicture(IntSize(1000, 2400), aspect = 1.775f))
    }
}
