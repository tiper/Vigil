package io.github.tiper.vigil.ui.feed

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.IntSize
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class JpegImageTest {
    private fun jpeg(width: Int, height: Int): ByteArray {
        val image = BufferedImage(width, height, BufferedImage.TYPE_INT_RGB)
        for (y in 0 until height) for (x in 0 until width) image.setRGB(x, y, (x * 255 / width shl 16) or (y * 255 / height))
        return ByteArrayOutputStream().also { ImageIO.write(image, "jpeg", it) }.toByteArray()
    }

    @Test
    fun decodesNoMoreThanATileNeeds() {
        // An eighth at a time: a quarter is the least that still covers 100 pixels.
        val picture = decodeJpeg(jpeg(640, 480), 100)
        assertEquals(160 to 120, picture.width to picture.height)
        // Still the whole picture: red to the right, blue to the bottom.
        val pixels = picture.toPixelMap()
        assertTrue(pixels[159, 0].red > 0.9f && pixels[0, 119].blue > 0.9f && pixels[0, 0].red < 0.1f)
    }

    @Test
    fun refusesAPictureThatClaimsMoreThan8K() {
        // A few bytes claiming 9000 × 9000 would take 324 MB to decode.
        val bomb = jpeg(64, 64).claiming(9000, 9000)
        assertFailsWith<IllegalArgumentException> { decodeJpeg(bomb, 0) }
        assertFailsWith<IllegalArgumentException> { decodeJpeg(bomb, 100) }
    }

    @Test
    fun refusesAPictureWhoseDataCannotBeDecoded() {
        val damaged = jpeg(640, 480).damaged()
        assertEquals(IntSize(640, 480), pictureSize(damaged))
        assertFails { decodeJpeg(damaged, 0) }
        assertFails { decodeJpeg(damaged, 100) }
    }

    @Test
    fun showsAPictureCutShortAsFarAsItGoes() {
        val whole = jpeg(640, 480)
        val picture = decodeJpeg(whole.copyOf(whole.size / 2), 0)
        assertEquals(640 to 480, picture.width to picture.height)
    }

    @Test
    fun readsAPicturesSizeFromItsHeader() {
        assertEquals(IntSize(642, 362), pictureSize(jpeg(642, 362)))
        assertEquals(null, pictureSize(jpeg(64, 64).claiming(9000, 9000)))
        assertEquals(null, pictureSize(byteArrayOf(1, 2, 3)))
        assertEquals(null, pictureSize(ByteArray(0)))
    }

    @Test
    fun decodesInFullWhereItsAllNeeded() {
        val picture = decodeJpeg(jpeg(642, 362), 1000)
        assertEquals(642 to 362, picture.width to picture.height)
    }

    @Test
    fun decodesInFullWhenTheSizeIsNotKnown() {
        val picture = decodeJpeg(jpeg(642, 362), 0)
        assertEquals(642 to 362, picture.width to picture.height)
    }

    @Test
    fun picksTheSmallestEighthThatCovers() {
        assertEquals(2, jpegEighths(640, 480, 160))
        assertEquals(3, jpegEighths(642, 362, 230))
        assertEquals(null, jpegEighths(642, 362, 1000))
        assertEquals(null, jpegEighths(642, 362, 0))
    }

    @Test
    fun samplesByHalvesWhileTheSideStaysCovered() {
        assertEquals(1, sampleSize(1920, 1000))
        assertEquals(2, sampleSize(1920, 960))
        assertEquals(4, sampleSize(1920, 400))
        assertEquals(1, sampleSize(1920, 0))
        assertEquals(1, sampleSize(0, 100))
    }

    @Test
    fun roundsUpAsTheDecoderDoes() {
        // 642 × 3 / 8 is 240.75, which the decoder makes 241.
        val picture = decodeJpeg(jpeg(642, 362), 230)
        assertEquals(241 to 136, picture.width to picture.height)
    }
}
