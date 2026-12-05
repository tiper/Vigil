package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.model.LumaFrame
import io.github.tiper.vigil.domain.service.KeyframeDecoder

/** This platform's way of decoding keyframes, which lives with its video decoding. */
expect val platformKeyframeDecoder: KeyframeDecoder

/** The side of the squares [LumaCells] averages, as a JPEG's 8×8 blocks. */
internal const val LUMA_CELL = 8

/**
 * The average brightness of each [LUMA_CELL]-wide square of a picture, as the DC values of a JPEG
 * would give, from its rows of 8-bit luma. Squares cut off at the right or bottom edge are left out.
 */
internal class LumaCells(pictureWidth: Int, pictureHeight: Int) {
    val width = pictureWidth / LUMA_CELL
    val height = pictureHeight / LUMA_CELL
    private val sums = IntArray(width * height)

    /** Adds row [y] of the picture, whose first pixel is at [offset] in [pixels], each [pixelStride] bytes after the last. */
    fun addRow(y: Int, pixels: ByteArray, offset: Int = 0, pixelStride: Int = 1) {
        val first = y / LUMA_CELL * width
        var at = offset
        for (cell in first until first + width) {
            var sum = 0
            repeat(LUMA_CELL) {
                sum += pixels[at].toInt() and 0xFF
                at += pixelStride
            }
            sums[cell] += sum
        }
    }

    fun frame(): LumaFrame = LumaFrame(width, height, IntArray(sums.size) { sums[it] / (LUMA_CELL * LUMA_CELL) })
}
