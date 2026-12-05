package io.github.tiper.vigil.domain.motion

import io.github.tiper.vigil.domain.model.LumaFrame
import io.github.tiper.vigil.domain.model.MotionSensitivity
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MotionDetectorTest {
    private val width = 40
    private val height = 24
    private val noise = Random(42)

    /** A grey scene with sensor noise, an optional bright square and a global brightness offset. */
    private fun frame(squareAt: Int? = null, brightness: Int = 0) = LumaFrame(
        width,
        height,
        IntArray(width * height) { i ->
            val x = i % width
            val y = i / width
            val base = 80 + (x * 2) + noise.nextInt(-4, 5) + brightness
            val inSquare = squareAt != null && x in squareAt until squareAt + 8 && y in 8 until 16
            (if (inSquare) base + 100 else base).coerceIn(0, 255)
        },
    )

    @Test
    fun ignoresMotionInLeftOutCells() {
        // At x 20, the square covers columns 5 and 6 and rows 3 to 6 of the grid.
        val detector = MotionDetector(MotionSensitivity.High, ignored = setOf(35, 36, 45, 46, 55, 56, 65, 66))
        repeat(5) { detector.update(frame(squareAt = null)) }
        assertFalse((0..4).any { detector.update(frame(squareAt = 20)) })
    }

    @Test
    fun aSmallerWatchedAreaIsEasierToFill() {
        val everything = MotionDetector(MotionSensitivity.Low)
        // At x 36, the square runs off the side: column 9 and rows 3 to 6.
        val corner = MotionDetector(MotionSensitivity.Low, ignored = (0 until 100).toSet() - setOf(39, 49, 59, 69))
        repeat(5) {
            everything.update(frame(squareAt = null))
            corner.update(frame(squareAt = null))
        }
        assertFalse((0..4).any { everything.update(frame(squareAt = 36)) })
        assertTrue((0..4).any { corner.update(frame(squareAt = 36)) })
    }

    @Test
    fun nothingLeftToWatchNeverFires() {
        val detector = MotionDetector(MotionSensitivity.High, ignored = (0 until 100).toSet())
        repeat(5) { detector.update(frame(squareAt = null)) }
        assertFalse((0..4).any { detector.update(frame(squareAt = 20)) })
    }

    @Test
    fun staticSceneIsNotMotion() {
        val detector = MotionDetector(MotionSensitivity.High)
        repeat(20) { assertFalse(detector.update(frame())) }
    }

    @Test
    fun lightsSwitchingOnIsNotMotion() {
        val detector = MotionDetector(MotionSensitivity.High)
        repeat(5) { detector.update(frame()) }
        repeat(5) { assertFalse(detector.update(frame(brightness = 60))) }
    }

    @Test
    fun aMovingObjectIsReportedOnTheSecondChangedFrame() {
        val detector = MotionDetector(MotionSensitivity.Medium)
        repeat(5) { detector.update(frame()) }
        assertFalse(detector.update(frame(squareAt = 4)))
        assertTrue(detector.update(frame(squareAt = 6)))
        // Reported once per run of changed frames, not on every frame.
        assertFalse(detector.update(frame(squareAt = 8)))
    }

    @Test
    fun aSingleGlitchIsIgnored() {
        val detector = MotionDetector(MotionSensitivity.Medium)
        repeat(5) { detector.update(frame()) }
        assertFalse(detector.update(frame(squareAt = 4)))
        assertFalse(detector.update(frame()))
        assertFalse(detector.update(frame()))
    }

    @Test
    fun lowSensitivityIgnoresSmallChanges() {
        // The square covers 64 of 960 cells (6.7%): enough for Medium, borderline for Low.
        val small = LumaFrame(width, height, frame().values.copyOf().also { values ->
            for (i in 0 until 30) values[i] += 100
        })
        val detector = MotionDetector(MotionSensitivity.Low)
        repeat(5) { detector.update(frame()) }
        assertFalse(detector.update(small))
        assertFalse(detector.update(small))
        assertEquals(0.06f, MotionSensitivity.Low.changedFraction)
    }
}
