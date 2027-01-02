package io.github.tiper.vigil.ui.feed

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import io.github.tiper.vigil.domain.model.PictureOrientation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A still JPEG, decoded off the main thread. Black until it's ready, or if there's none or it can't be decoded. */
@Composable
fun JpegImage(
    jpeg: ByteArray?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    orientation: PictureOrientation = PictureOrientation(),
    zoom: Zoom = Zoom.None,
) {
    // Either side, since the picture may be turned.
    var longestSide by remember { mutableIntStateOf(0) }
    val bitmap by produceState<ImageBitmap?>(null, jpeg, longestSide > 0) {
        val side = longestSide
        if (side > 0) value = jpeg?.let { decodeStill(it, side) }
    }
    StillImage(bitmap, contentDescription, modifier.onSizeChanged { longestSide = maxOf(it.width, it.height) }, contentScale, orientation, zoom)
}

/** A picture already decoded, or black while there's none. */
@Composable
internal fun StillImage(
    bitmap: ImageBitmap?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop,
    orientation: PictureOrientation = PictureOrientation(),
    zoom: Zoom = Zoom.None,
) {
    Box(modifier.background(Color.Black)) {
        if (bitmap != null) {
            Image(bitmap, contentDescription, Modifier.matchParentSize().zoomed(zoom).oriented(orientation), contentScale = contentScale)
        }
    }
}

/**
 * [jpeg] decoded off the main thread, with its longest side at least [longestSide] or all of it;
 * `null` if it can't be decoded, or is too big a picture to be ([pictureSize]).
 */
suspend fun decodeStill(jpeg: ByteArray, longestSide: Int): ImageBitmap? =
    withContext(Dispatchers.Default) { runCatching { decodeFrame(jpeg, longestSide) }.getOrNull() }

/** [jpeg] in full if [longestSide] is 0, not knowing yet what it's needed for. */
internal fun decodeFrame(jpeg: ByteArray, longestSide: Int, ring: FrameRing<ImageBitmap>? = null): ImageBitmap =
    decodeJpeg(jpeg, longestSide, ring)

/**
 * [jpeg] with its longest side at least [longestSide], if decoding less of it saves anything here;
 * all of it for `0`.
 *
 * @param ring bitmaps to decode into again. Only Android does: Skia copies a bitmap that can still
 * change each time it's drawn, so elsewhere a new one a picture costs less than reusing one.
 */
internal expect fun decodeJpeg(jpeg: ByteArray, longestSide: Int, ring: FrameRing<ImageBitmap>? = null): ImageBitmap

/**
 * The size [picture]'s header gives, without decoding the rest; `null` if it isn't a picture or
 * doesn't [fitsPixelBudget]. Ask before decoding a camera's picture anywhere but here.
 */
expect fun pictureSize(picture: ByteArray): IntSize?

/**
 * Whether a [width] by [height] picture is no bigger than 8K, more than any camera sends. A camera
 * can send a few bytes that claim to be far bigger, and decoding them would run out of memory.
 */
internal fun fitsPixelBudget(width: Int, height: Int): Boolean = width.toLong() * height <= MOST_PIXELS

/** Throws [IllegalArgumentException] where a [width] by [height] picture doesn't [fitsPixelBudget]. */
internal fun checkPixelBudget(width: Int, height: Int): Unit = require(fitsPixelBudget(width, height)) { "A ${width}×$height picture is too big" }

/**
 * The fewest eighths of a [width] by [height] JPEG that still cover [longestSide], as Skia's decoder
 * can scale while decoding; `null` where all of it is needed, or for `0`.
 */
internal fun jpegEighths(width: Int, height: Int, longestSide: Int): Int? {
    if (longestSide <= 0) return null
    return (1 until 8).firstOrNull { maxOf(eighths(width, it), eighths(height, it)) >= longestSide }
}

/** [size] scaled by [eighths] / 8, rounded up as the JPEG decoder rounds it. */
internal fun eighths(size: Int, eighths: Int): Int = (size * eighths + 7) / 8

/** The largest power of two to divide a [longest]-pixel side by that still covers [longestSide]; 1 for `0`. */
internal fun sampleSize(longest: Int, longestSide: Int): Int {
    if (longestSide <= 0) return 1
    var scale = 1
    while (longest / (scale * 2) >= longestSide) scale *= 2
    return scale
}

/**
 * A picture decoded [into] a free bitmap of this ring that [fits] it, or else a [new] one, which
 * the ring keeps for later.
 *
 * @param into throws [IllegalArgumentException] when the bitmap won't do after all. That one stays
 * given out until a newer picture is shown.
 */
internal fun <T : Any> FrameRing<T>?.decodeReusing(fits: (T) -> Boolean, into: (T) -> Unit, new: () -> T): T {
    this?.take(fits)?.let { reused ->
        try {
            into(reused)
            return reused
        } catch (_: IllegalArgumentException) {
            // A new one does instead.
        }
    }
    return new().also { this?.add(it) }
}

private const val MOST_PIXELS = 7680 * 4320
