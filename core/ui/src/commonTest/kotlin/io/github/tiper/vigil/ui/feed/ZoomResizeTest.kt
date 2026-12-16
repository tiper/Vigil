package io.github.tiper.vigil.ui.feed

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals

class ZoomResizeTest {
    @Test
    fun aPictureThatGrowsShowsTheSameSpot() {
        val zoom = Zoom(2f, Offset(100f, -50f)).resized(IntSize(1000, 500), IntSize(2000, 1000), aspect = 2f)
        assertEquals(Zoom(2f, Offset(200f, -100f)), zoom)
    }

    @Test
    fun oneThatStaysTheSameSizeInATallerViewStaysPut() {
        val zoom = Zoom(4f, Offset(100f, 300f))
        assertEquals(zoom, zoom.resized(IntSize(1080, 608), IntSize(1080, 2400), aspect = 16f / 9f))
    }

    @Test
    fun oneThatWasntZoomedStaysSo() {
        assertEquals(Zoom.None, Zoom.None.resized(IntSize.Zero, IntSize(1000, 500), aspect = 2f))
    }
}
