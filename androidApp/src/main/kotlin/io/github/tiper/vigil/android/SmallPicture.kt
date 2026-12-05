package io.github.tiper.vigil.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlin.math.max

/**
 * Decodes [jpeg] for showing it [side] pixels along its longest side: at the smallest size the
 * decoder offers that's no smaller than that, so that a camera's full picture, megabytes of it, is
 * never held for a widget or the car to show a corner's worth. `null` if it isn't a picture.
 */
internal fun decodeSmall(jpeg: ByteArray, side: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
    val sampled = BitmapFactory.Options().apply { inSampleSize = max(1, max(bounds.outWidth, bounds.outHeight) / side) }
    return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, sampled)
}
