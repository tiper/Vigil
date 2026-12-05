package io.github.tiper.vigil.ui.feed

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ZoomTest {
    private val size = IntSize(400, 200)

    @Test
    fun zoomingAboutTheCentreDoesNotMove() {
        val zoom = Zoom.None.transformed(2f, Offset(200f, 100f), Offset.Zero, size)
        assertEquals(Zoom(2f, Offset.Zero), zoom)
    }

    @Test
    fun keepsThePointUnderTheFocusInPlace() {
        // At 2x about the top-left quarter point, that point stays put: the picture moves by its distance from the centre.
        val zoom = Zoom.None.transformed(2f, Offset(100f, 50f), Offset.Zero, size)
        assertEquals(Offset(100f, 50f), zoom.offset)
    }

    @Test
    fun neverUncoversTheView() {
        val zoom = Zoom(2f).transformed(1f, Offset(200f, 100f), Offset(1000f, -1000f), size)
        assertEquals(Offset(200f, -100f), zoom.offset)
    }

    @Test
    fun staysWithinItsLimits() {
        assertEquals(Zoom.MAX_SCALE, Zoom(4f).transformed(10f, Offset.Zero, Offset.Zero, size).scale)
        val out = Zoom(2f, Offset(50f, 20f)).transformed(0.1f, Offset.Zero, Offset.Zero, size)
        assertEquals(Zoom.None, out)
        assertFalse(out.isZoomed)
        assertTrue(Zoom(1.5f).isZoomed)
    }
}
