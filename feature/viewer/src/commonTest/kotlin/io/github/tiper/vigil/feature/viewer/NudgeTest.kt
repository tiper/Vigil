package io.github.tiper.vigil.feature.viewer

import io.github.tiper.vigil.domain.model.PtzVelocity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class NudgeTest {
    private val sent = mutableListOf<String>()

    @Test
    fun aCameraIsStoppedEvenIfTheButtonGoesMidMove() = runTest {
        val button = CoroutineScope(coroutineContext + Job())
        button.nudge(PtzVelocity(zoom = PTZ_SPEED), onMove = { sent += "move" }, onStop = { sent += "stop" })
        runCurrent()
        assertEquals(listOf("move"), sent)

        button.cancel()
        runCurrent()
        assertEquals(listOf("move", "stop"), sent)
    }
}
