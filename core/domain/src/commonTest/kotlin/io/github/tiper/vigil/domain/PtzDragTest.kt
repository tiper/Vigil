package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.domain.usecase.PictureShift
import io.github.tiper.vigil.domain.usecase.PtzDrag
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class PtzDragTest {
    private val sent = mutableListOf<String>()

    /** JavaScript prints 1f as "1", so what's expected is written the way it's recorded. */
    private fun move(at: Long, pan: Float, tilt: Float) = "$at move $pan,$tilt"

    private fun TestScope.drag(canStep: Boolean) = PtzDrag(
        step = { if (canStep) sent += "step ${it.pan},${it.tilt}"; canStep },
        move = { sent += move(currentTime, it.pan, it.tilt) },
        stop = { sent += "${currentTime} stop" },
    )

    @Test
    fun picturePulledRightAndDownStepsTheCameraLeftAndUp() = runTest {
        drag(canStep = true).turn(PictureShift(0.5f, 0.5f))
        assertEquals(listOf("step ${-0.5f * PtzDrag.STEP_ACROSS},${0.5f * PtzDrag.STEP_UP}"), sent)
    }

    @Test
    fun amountsTooSmallToStepAddUp() = runTest {
        val drag = drag(canStep = true)
        repeat(3) { drag.turn(PictureShift(0.006f, 0f)) }
        assertEquals(1, sent.size)
    }

    @Test
    fun aCameraThatCantStepGetsATapForEachWay() = runTest {
        drag(canStep = false).turn(PictureShift(-0.25f, 0.25f))
        assertEquals(listOf(move(0, 1f, 0f), "625 stop", move(625, 0f, 1f), "1000 stop"), sent)
    }

    @Test
    fun tinyDragsOnATapCameraWaitForTheShortestTap() = runTest {
        val drag = drag(canStep = false)
        drag.turn(PictureShift(-0.0078125f, 0f))
        assertEquals(emptyList(), sent)
        drag.turn(PictureShift(-0.0078125f, 0f))
        assertEquals(listOf(move(0, 1f, 0f), "40 stop"), sent)
    }

    @Test
    fun cancellingMidTapStillStops() = runTest {
        val job = launch { drag(canStep = false).turn(PictureShift(-1f, 0f)) }
        advanceTimeBy(100)
        runCurrent()
        job.cancel()
        job.join()
        assertEquals(listOf(move(0, 1f, 0f), "100 stop"), sent)
    }
}
