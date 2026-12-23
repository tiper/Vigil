package io.github.tiper.vigil.ui.feed

import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.IntSize
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.CGSizeMake
import platform.UIKit.UIColor
import platform.UIKit.UIGraphicsBeginImageContext
import platform.UIKit.UIGraphicsEndImageContext
import platform.UIKit.UIGraphicsGetImageFromCurrentImageContext
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIRectFill
import platform.posix.memcpy

@OptIn(ExperimentalForeignApi::class)
class JpegImageTest {
    @Test
    fun decodesAtTheSizeAskedFor() {
        val picture = decodeFrame(jpeg(800.0, 400.0), 100)
        assertEquals(100 to 50, picture.width to picture.height)
        val pixels = picture.toPixelMap()
        val top = pixels[50, 10]
        val bottom = pixels[50, 40]
        assertTrue(top.red > 0.9f && top.blue < 0.1f, "not red: $top")
        assertTrue(bottom.blue > 0.9f && bottom.red < 0.1f, "not blue: $bottom")
        assertEquals(1f, top.alpha)
    }

    @Test
    fun decodesInFullWhenTheSizeIsNotKnownYet() {
        val picture = decodeFrame(jpeg(80.0, 40.0), 0)
        assertEquals(80 to 40, picture.width to picture.height)
    }

    @Test
    fun refusesAPictureThatClaimsMoreThan8K() {
        val bomb = jpeg(64.0, 64.0).claiming(9000, 9000)
        assertFailsWith<IllegalArgumentException> { decodeFrame(bomb, 0) }
        assertFailsWith<IllegalArgumentException> { decodeFrame(bomb, 100) }
    }

    @Test
    fun refusesAPictureWhoseDataCannotBeDecoded() {
        val damaged = jpeg(640.0, 480.0).damaged()
        assertEquals(IntSize(640, 480), pictureSize(damaged))
        assertFails { decodeFrame(damaged, 0) }
        assertFails { decodeFrame(damaged, 100) }
    }

    @Test
    fun showsAPictureCutShortAsFarAsItGoes() {
        val whole = jpeg(640.0, 480.0)
        val picture = decodeFrame(whole.copyOf(whole.size / 2), 0)
        assertEquals(640 to 480, picture.width to picture.height)
    }

    @Test
    fun readsAPicturesSizeFromItsHeader() {
        assertEquals(IntSize(80, 40), pictureSize(jpeg(80.0, 40.0)))
        assertEquals(null, pictureSize(jpeg(64.0, 64.0).claiming(9000, 9000)))
        assertEquals(null, pictureSize(byteArrayOf(1, 2, 3)))
    }

    /** Red above blue, which shows if it comes out upside down. */
    private fun jpeg(width: Double, height: Double): ByteArray {
        UIGraphicsBeginImageContext(CGSizeMake(width, height))
        UIColor.redColor.setFill()
        UIRectFill(CGRectMake(0.0, 0.0, width, height / 2))
        UIColor.blueColor.setFill()
        UIRectFill(CGRectMake(0.0, height / 2, width, height / 2))
        val image = UIGraphicsGetImageFromCurrentImageContext()!!
        UIGraphicsEndImageContext()
        val data = UIImageJPEGRepresentation(image, 0.9)!!
        return ByteArray(data.length.toInt()).also { bytes ->
            bytes.usePinned { memcpy(it.addressOf(0), data.bytes, data.length.convert()) }
        }
    }
}
