package io.github.tiper.vigil.ui.feed

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize

/** A grid of small pictures would otherwise decode every frame of every camera in full. */
internal actual fun decodeJpeg(jpeg: ByteArray, longestSide: Int, ring: FrameRing<ImageBitmap>?): ImageBitmap {
    val bounds = boundsOf(jpeg)
    checkPixelBudget(bounds.outWidth, bounds.outHeight)
    val scale = sampleSize(maxOf(bounds.outWidth, bounds.outHeight), longestSide)
    // Half the memory, for a difference that doesn't show at this size.
    val config = if (longestSide in 1 until SMALL_PICTURE) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
    val options = BitmapFactory.Options().apply {
        inSampleSize = scale
        inPreferredConfig = config
        // Only a mutable bitmap can be decoded into again.
        inMutable = ring != null
    }
    val known = bounds.outWidth > 0 && bounds.outHeight > 0
    val bytes = sampled(bounds.outWidth, scale).toLong() * sampled(bounds.outHeight, scale) * if (config == Bitmap.Config.RGB_565) 2 else 4
    return ring.decodeReusing(
        fits = { known && it.asAndroidBitmap().let { old -> old.isMutable && old.config == config && old.allocationByteCount >= bytes } },
        into = {
            options.inBitmap = it.asAndroidBitmap()
            try {
                checkNotNull(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)) { "Not a picture" }
            } finally {
                options.inBitmap = null
            }
        },
        new = { checkNotNull(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)) { "Not a picture" }.asImageBitmap() },
    )
}

actual fun pictureSize(picture: ByteArray): IntSize? = boundsOf(picture).run {
    IntSize(outWidth, outHeight).takeIf { outWidth > 0 && outHeight > 0 && fitsPixelBudget(outWidth, outHeight) }
}

/**
 * Decodes [jpeg] for showing it [side] pixels along its longest side: at the smallest size the
 * decoder offers that's no smaller than that, so that a camera's full picture, megabytes of it, is
 * never held for a notification, a widget or the car to show a corner's worth. `null` if it isn't a
 * picture, or is too big a one ([pictureSize]).
 */
fun decodeSmall(jpeg: ByteArray, side: Int): Bitmap? {
    val size = pictureSize(jpeg) ?: return null
    val sampled = BitmapFactory.Options().apply { inSampleSize = sampleSize(maxOf(size.width, size.height), side) }
    return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, sampled)
}

/** What [picture]'s header says of it; sizes of -1 if it isn't a picture. */
private fun boundsOf(picture: ByteArray) = BitmapFactory.Options().apply {
    inJustDecodeBounds = true
    BitmapFactory.decodeByteArray(picture, 0, picture.size, this)
}

/** [size] decoded at 1 / [scale], rounded up, so that a bitmap is never thought big enough when it isn't. */
private fun sampled(size: Int, scale: Int): Int = (size + scale - 1) / scale

private const val SMALL_PICTURE = 720
