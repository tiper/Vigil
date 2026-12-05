package io.github.tiper.vigil.domain.usecase

import io.github.tiper.vigil.domain.model.PtzVelocity
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sign
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** A distance across a picture, as fractions of its width and height: right and down are positive. */
data class PictureShift(val x: Float, val y: Float) {
    operator fun plus(other: PictureShift) = PictureShift(x + other.x, y + other.y)
    operator fun unaryMinus() = PictureShift(-x, -y)
}

/**
 * Turns a camera so that its picture moves as if dragged. Nothing says how far a camera turns for a
 * command, so this goes by what's typical: small amounts of a drag are kept until they add up to a
 * move the camera can make. A camera that can't step ([step] says so) gets a tap instead, a move
 * and a stop, which always ends: nothing has to be sent later to stop the camera.
 *
 * @param step turns the camera a small amount as seen on screen and no further; whether it can.
 * @param move turns the camera that way on screen until [stop].
 */
class PtzDrag(
    private val step: suspend (PtzVelocity) -> Boolean,
    private val move: suspend (PtzVelocity) -> Unit,
    private val stop: suspend () -> Unit,
) {
    private var owed = PictureShift(0f, 0f)
    private var stepping = true

    /** Moves the picture by [shift]. To bring a point to the middle, that's minus where it is from there. */
    suspend fun turn(shift: PictureShift) {
        owed += shift
        if (stepping) {
            // The picture going right takes the camera left, and going down takes it up.
            val amount = PtzVelocity(pan = -owed.x * STEP_ACROSS, tilt = owed.y * STEP_UP)
            if (max(abs(amount.pan), abs(amount.tilt)) < SMALLEST_STEP) return
            stepping = step(amount)
            if (stepping) {
                owed = PictureShift(0f, 0f)
                return
            }
        }
        val across = TAP_ACROSS * abs(owed.x).toDouble()
        if (across >= SHORTEST_TAP) {
            tap(PtzVelocity(pan = -sign(owed.x)), across)
            owed = owed.copy(x = 0f)
        }
        val up = TAP_UP * abs(owed.y).toDouble()
        if (up >= SHORTEST_TAP) {
            tap(PtzVelocity(tilt = sign(owed.y)), up)
            owed = owed.copy(y = 0f)
        }
    }

    private suspend fun tap(velocity: PtzVelocity, time: Duration) {
        move(velocity)
        try {
            delay(time)
        } finally {
            // Being cancelled mustn't leave the camera turning.
            withContext(NonCancellable) { stop() }
        }
    }

    companion object {
        /** The steps that move a picture by all of its width, or height: about 90° by 55° of a motor's 360°. */
        const val STEP_ACROSS = 0.35f
        const val STEP_UP = 0.2f
        const val SMALLEST_STEP = 0.005f

        /** The time at full speed that does the same. */
        val TAP_ACROSS: Duration = 2500.milliseconds
        val TAP_UP: Duration = 1500.milliseconds
        val SHORTEST_TAP: Duration = 30.milliseconds
    }
}
