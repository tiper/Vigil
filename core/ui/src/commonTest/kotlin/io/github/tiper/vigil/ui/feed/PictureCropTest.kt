package io.github.tiper.vigil.ui.feed

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PictureCropTest {
    @Test
    fun theYiDomesSubStreamIsGrabbedWithoutItsPadding() {
        // Coded 640×368; the last 8 rows are green padding, past the crop.
        val yiSub = DecodedPicture(width = 640, height = 368, cropLeft = 0, cropTop = 0, cropRight = 639, cropBottom = 359)

        assertEquals(PictureArea(left = 0, top = 0, right = 640, bottom = 360), yiSub.picture())
    }

    @Test
    fun aCropOnEverySideIsKeptExactly() {
        val picture = DecodedPicture(width = 1000, height = 500, cropLeft = 100, cropTop = 50, cropRight = 899, cropBottom = 449)

        assertEquals(PictureArea(left = 100, top = 50, right = 900, bottom = 450), picture.picture())
    }

    @Test
    fun aPictureWithNothingToCropIsGrabbedWhole() {
        val whole = DecodedPicture(width = 1920, height = 1088, cropLeft = 0, cropTop = 0, cropRight = 1919, cropBottom = 1087)

        assertEquals(PictureArea(left = 0, top = 0, right = 1920, bottom = 1088), whole.picture())
    }

    @Test
    fun aCropTheBufferCantHoldIsNotTrusted() {
        assertNull(DecodedPicture(640, 368, cropLeft = 0, cropTop = 0, cropRight = 639, cropBottom = 368).picture())
        assertNull(DecodedPicture(640, 368, cropLeft = -1, cropTop = 0, cropRight = 639, cropBottom = 359).picture())
        assertNull(DecodedPicture(640, 368, cropLeft = 10, cropTop = 0, cropRight = 9, cropBottom = 359).picture())
        assertNull(DecodedPicture(0, 0, cropLeft = 0, cropTop = 0, cropRight = -1, cropBottom = -1).picture())
    }

    @Test
    fun paddingBelowTheCropIsKeptTwoRowsAwayFrom() {
        // The last picture rows share colour with the padding, and smoothing blends it in.
        val yiSub = DecodedPicture(width = 640, height = 360, cropLeft = 0, cropTop = 0, cropRight = 639, cropBottom = 359, paddedBelow = true)

        assertEquals(PictureArea(left = 0, top = 0, right = 640, bottom = 358), yiSub.picture())
        assertEquals(360f / 358, yiSub.liveScaleY())
    }

    @Test
    fun aPictureWithoutPaddingBelowIsShownWhole() {
        val main = DecodedPicture(width = 1920, height = 1088, cropLeft = 0, cropTop = 0, cropRight = 1919, cropBottom = 1087, paddedBelow = false)

        assertEquals(PictureArea(left = 0, top = 0, right = 1920, bottom = 1088), main.picture())
        assertEquals(1f, main.liveScaleY())
    }

    @Test
    fun aPictureTooShortToLoseRowsIsShownWhole() {
        val tiny = DecodedPicture(width = 16, height = 4, cropLeft = 0, cropTop = 0, cropRight = 15, cropBottom = 3, paddedBelow = true)

        assertEquals(PictureArea(left = 0, top = 0, right = 16, bottom = 4), tiny.picture())
        assertEquals(1f, tiny.liveScaleY())
    }
}
