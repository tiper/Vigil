package io.github.tiper.vigil.domain.motion

import io.github.tiper.vigil.domain.model.LumaFrame
import io.github.tiper.vigil.domain.model.MotionGrid
import io.github.tiper.vigil.domain.model.MotionSensitivity
import kotlin.math.abs

/**
 * Background subtraction on coarse greyscale frames.
 *
 * Each cell is compared with a slowly adapting background. The average difference is
 * subtracted first, so lights switching on or a camera flipping to infrared doesn't count as
 * motion. Motion is reported once [sensitivity]'s share of cells has changed in [framesInARow]
 * frames in a row, which filters out single noisy frames. Cells in the [ignored] parts of the picture
 * count for nothing, and the share is of the cells left.
 */
class MotionDetector(
    private val sensitivity: MotionSensitivity,
    private val cellThreshold: Int = 24,
    private val adaptation: Float = 0.08f,
    private val framesInARow: Int = 2,
    private val ignored: Set<Int> = emptySet(),
) {
    private var background: FloatArray? = null
    private var watched = BooleanArray(0)
    private var watchedCount = 0
    private var width = 0
    private var height = 0
    private var changedFrames = 0

    /** Whether the last frame was of motion still going on, long after [update] reported it starting. */
    val isMoving: Boolean get() = changedFrames >= framesInARow

    /** Feeds the next frame; returns true when motion is detected. */
    fun update(frame: LumaFrame): Boolean {
        val bg = background
        if (bg == null || frame.width != width || frame.height != height) {
            background = FloatArray(frame.values.size) { frame.values[it].toFloat() }
            width = frame.width
            height = frame.height
            changedFrames = 0
            watched = BooleanArray(frame.values.size) { i ->
                (i / width * MotionGrid.SIDE / height) * MotionGrid.SIDE + (i % width * MotionGrid.SIDE / width) !in ignored
            }
            watchedCount = watched.count { it }
            return false
        }
        if (watchedCount == 0) return false
        val values = frame.values
        var meanDelta = 0f
        for (i in values.indices) if (watched[i]) meanDelta += values[i] - bg[i]
        meanDelta /= watchedCount

        var changed = 0
        for (i in values.indices) {
            if (watched[i] && abs(values[i] - bg[i] - meanDelta) > cellThreshold) changed++
            bg[i] += (values[i] - bg[i]) * adaptation
        }
        val moving = changed >= watchedCount * sensitivity.changedFraction
        changedFrames = if (moving) changedFrames + 1 else 0
        return changedFrames == framesInARow
    }
}
