package io.github.tiper.vigil.ui.feed

/**
 * A decoded picture as the decoder hands it over: [width] × [height] of buffer, of which the
 * crop (inclusive, as Android's MediaFormat gives it) is the picture. Encoders round the size up
 * to whole macroblocks, so a 640×360 stream is coded 640×368, and the 8 rows past the crop are
 * padding — often green.
 */
internal data class DecodedPicture(
    val width: Int,
    val height: Int,
    val cropLeft: Int,
    val cropTop: Int,
    val cropRight: Int,
    val cropBottom: Int,
    /** Whether the stream codes rows below the picture, which the crop hides. */
    val paddedBelow: Boolean = false,
)

/** An area of a buffer in pixels, [right] and [bottom] exclusive. */
internal data class PictureArea(val left: Int, val top: Int, val right: Int, val bottom: Int)

/**
 * Where in the buffer the picture is, or null if the crop doesn't fit in it. Over padding, less
 * [BLEED_ROWS]: in 4:2:0 each two rows share their colour, and smoothing as the picture is scaled
 * blends the padding's colour into the last rows — the Yi Dome's padding is pure green.
 */
internal fun DecodedPicture.picture(): PictureArea? {
    val fits = cropLeft in 0..cropRight && cropTop in 0..cropBottom && cropRight < width && cropBottom < height
    return if (fits) PictureArea(cropLeft, cropTop, cropRight + 1, cropBottom + 1 - bleed()) else null
}

/** How much taller the live view draws the picture, anchored at its top, so its last rows fall outside it. */
internal fun DecodedPicture.liveScaleY(): Float {
    val rows = cropBottom - cropTop + 1
    val bleed = bleed()
    return if (bleed == 0) 1f else rows.toFloat() / (rows - bleed)
}

/** The rows left out over padding, unless the picture is too short to spare them. */
private fun DecodedPicture.bleed(): Int = if (paddedBelow && cropBottom - cropTop + 1 > BLEED_ROWS * 4) BLEED_ROWS else 0

/** One row of colour in 4:2:0, and the one smoothing reaches. */
private const val BLEED_ROWS = 2
