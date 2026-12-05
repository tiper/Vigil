package io.github.tiper.vigil.ui.feed

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat

/** A grid of small pictures would otherwise decode every frame of every camera in full. */
internal actual fun decodeJpeg(jpeg: ByteArray, longestSide: Int, ring: FrameRing<ImageBitmap>?): ImageBitmap =
    runCatching { scaledJpeg(jpeg, longestSide) }.getOrNull() ?: jpeg.decodeToImageBitmap()

/** [jpeg] decoded at a fraction of its size ([jpegEighths]); `null` where all of it is needed. */
private fun scaledJpeg(jpeg: ByteArray, longestSide: Int): ImageBitmap? {
    val data = Data.makeFromBytes(jpeg)
    val codec = try {
        Codec.makeFromData(data)
    } finally {
        data.close()
    }
    try {
        if (codec.encodedImageFormat != EncodedImageFormat.JPEG) return null
        val eighths = jpegEighths(codec.width, codec.height, longestSide) ?: return null
        val bitmap = Bitmap()
        if (!bitmap.allocPixels(codec.imageInfo.withWidthHeight(eighths(codec.width, eighths), eighths(codec.height, eighths)))) return null
        codec.readPixels(bitmap)
        bitmap.setImmutable()
        return bitmap.asComposeImageBitmap()
    } finally {
        codec.close()
    }
}
