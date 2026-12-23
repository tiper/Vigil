package io.github.tiper.vigil.ui.feed

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.IntVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.interpretCPointer
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import platform.CoreFoundation.CFDataCreateWithBytesNoCopy
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFNumberCreate
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.kCFAllocatorNull
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFNumberIntType
import platform.CoreGraphics.CGBitmapContextCreate
import platform.CoreGraphics.CGImageAlphaInfo
import platform.CoreGraphics.CGColorSpaceCreateDeviceRGB
import platform.CoreGraphics.CGColorSpaceRelease
import platform.CoreGraphics.CGContextDrawImage
import platform.CoreGraphics.CGContextRelease
import platform.CoreGraphics.CGImageGetHeight
import platform.CoreGraphics.CGImageGetWidth
import platform.CoreGraphics.CGImageRef
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGRectMake
import platform.CoreGraphics.kCGBitmapByteOrder32Big
import platform.ImageIO.CGImageSourceCreateThumbnailAtIndex
import platform.ImageIO.CGImageSourceCreateWithData
import platform.ImageIO.kCGImageSourceCreateThumbnailFromImageAlways
import platform.ImageIO.kCGImageSourceThumbnailMaxPixelSize

@OptIn(ExperimentalForeignApi::class)
internal actual fun decodeJpeg(jpeg: ByteArray, longestSide: Int, ring: FrameRing<ImageBitmap>?): ImageBitmap {
    checkPixelBudget(jpeg)
    return jpeg.takeIf { longestSide > 0 }?.smallImage(longestSide)?.let { image ->
        try {
            image.toBitmap()?.asComposeImageBitmap()
        } finally {
            CGImageRelease(image)
        }
    } ?: jpeg.decodeToImageBitmap()
}

/** ImageIO decodes a JPEG at a fraction of its size, rather than decoding all of it to shrink it after. */
@OptIn(ExperimentalForeignApi::class)
private fun ByteArray.smallImage(longestSide: Int): CGImageRef? = usePinned { pinned ->
    val data = CFDataCreateWithBytesNoCopy(null, pinned.addressOf(0).reinterpret(), size.convert(), kCFAllocatorNull)
    val source = CGImageSourceCreateWithData(data, null)
    val options = CFDictionaryCreateMutable(null, 2, null, null)
    val maximum = memScoped {
        val side = alloc<IntVar>().apply { value = longestSide }
        CFNumberCreate(null, kCFNumberIntType, side.ptr)
    }
    CFDictionarySetValue(options, kCGImageSourceCreateThumbnailFromImageAlways, kCFBooleanTrue)
    CFDictionarySetValue(options, kCGImageSourceThumbnailMaxPixelSize, maximum)
    source?.let { CGImageSourceCreateThumbnailAtIndex(it, 0u, options) }.also {
        CFRelease(maximum)
        CFRelease(options)
        source?.let(::CFRelease)
        CFRelease(data)
    }
}

/** The image's pixels, copied into a bitmap that never changes. */
@OptIn(ExperimentalForeignApi::class)
internal fun CGImageRef.toBitmap(): Bitmap? {
    val width = CGImageGetWidth(this).toInt()
    val height = CGImageGetHeight(this).toInt()
    val bitmap = Bitmap()
    if (!bitmap.allocPixels(ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.OPAQUE))) return null
    val pixels = bitmap.peekPixels() ?: return null
    val colors = CGColorSpaceCreateDeviceRGB()
    val context = CGBitmapContextCreate(
        interpretCPointer<ByteVar>(pixels.addr), width.convert(), height.convert(), 8u, bitmap.rowBytes.convert(), colors,
        CGImageAlphaInfo.kCGImageAlphaPremultipliedLast.value or kCGBitmapByteOrder32Big,
    )
    CGColorSpaceRelease(colors)
    CGContextDrawImage(context, CGRectMake(0.0, 0.0, width.toDouble(), height.toDouble()), this)
    CGContextRelease(context)
    pixels.close()
    bitmap.setImmutable()
    return bitmap.takeIf { context != null }
}
