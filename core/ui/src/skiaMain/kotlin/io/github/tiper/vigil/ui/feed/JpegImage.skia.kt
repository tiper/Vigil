package io.github.tiper.vigil.ui.feed

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.unit.IntSize
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Codec
import org.jetbrains.skia.Data
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo

/**
 * [picture] decoded by Skia, once its header shows it [fitsPixelBudget]: a JPEG at a fraction of its
 * size ([jpegEighths]) where that still covers [longestSide], anything else in full.
 */
internal fun decodeSkia(picture: ByteArray, longestSide: Int): ImageBitmap =
    picture.withCodec { codec ->
        checkPixelBudget(codec.width, codec.height)
        runCatching { codec.scaled(longestSide) }.getOrNull()
    } ?: decodeInFull(picture)

/**
 * All of [picture]. Throws where its data can't be decoded, which Compose's own `decodeToImageBitmap`
 * makes an empty picture of; one cut short still comes out as far as it goes.
 */
internal fun decodeInFull(picture: ByteArray): ImageBitmap {
    val image = Image.makeFromEncoded(picture)
    try {
        val bitmap = Bitmap()
        check(bitmap.allocPixels(ImageInfo.makeN32Premul(image.width, image.height)) && image.readPixels(bitmap)) { "Not a picture" }
        bitmap.setImmutable()
        return bitmap.asComposeImageBitmap()
    } finally {
        image.close()
    }
}

/** Throws [IllegalArgumentException] where [picture]'s header says it doesn't [fitsPixelBudget]. */
internal fun checkPixelBudget(picture: ByteArray): Unit = picture.withCodec { checkPixelBudget(it.width, it.height) }

actual fun pictureSize(picture: ByteArray): IntSize? =
    runCatching { picture.withCodec { IntSize(it.width, it.height) } }.getOrNull()?.takeIf { fitsPixelBudget(it.width, it.height) }

/**
 * [block] given this picture's codec, which reads only its header until asked for pixels. Closed by
 * hand, as Skia's objects are only [AutoCloseable] on the JVM.
 */
private inline fun <T> ByteArray.withCodec(block: (Codec) -> T): T {
    val data = Data.makeFromBytes(this)
    val codec = try {
        Codec.makeFromData(data)
    } finally {
        data.close()
    }
    try {
        return block(codec)
    } finally {
        codec.close()
    }
}

/** This JPEG decoded at a fraction of its size; `null` where all of it is needed. */
private fun Codec.scaled(longestSide: Int): ImageBitmap? {
    if (encodedImageFormat != EncodedImageFormat.JPEG) return null
    val eighths = jpegEighths(width, height, longestSide) ?: return null
    val bitmap = Bitmap()
    if (!bitmap.allocPixels(imageInfo.withWidthHeight(eighths(width, eighths), eighths(height, eighths)))) return null
    readPixels(bitmap)
    bitmap.setImmutable()
    return bitmap.asComposeImageBitmap()
}
