package io.github.tiper.vigil.android.devicecamera

import io.github.tiper.vigil.domain.model.DeviceCameraMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

class CameraWantedTest {
    private val mode = DeviceCameraMode(1280, 720, 30)

    @Test
    fun anyoneWantingTheCameraCountsTheSame() = runBlocking {
        assertEquals(listOf(true), cameraWanted(flowOf(1), flowOf(0), flowOf(0), 1.hours).toList())
        assertEquals(listOf(true), cameraWanted(flowOf(0), flowOf(1), flowOf(0), 1.hours).toList())
        assertEquals(listOf(true), cameraWanted(flowOf(0), flowOf(0), flowOf(1), 1.hours).toList())
    }

    @Test
    fun nobodyWantingItIsToldOnlyAfterTheRest() = runBlocking {
        val started = TimeSource.Monotonic.markNow()

        assertEquals(listOf(false), cameraWanted(flowOf(0), flowOf(0), flowOf(0), 50.milliseconds).toList())
        assertTrue(started.elapsedNow() >= 50.milliseconds)
    }

    @Test
    fun aViewerBackBeforeTheRestEndsKeepsItWanted() = runBlocking {
        val whole = flow {
            emit(1)
            emit(0)
            delay(10.milliseconds)
            emit(1)
        }

        val told = cameraWanted(whole, flowOf(0), flowOf(0), 1.hours).toList()

        assertFalse(false in told)
        assertEquals(true, told.last())
    }

    @Test
    fun runsBeforeItStreamsWithNobodyWatching() = runBlocking {
        val awake = cameraAwake(MutableStateFlow(null), flowOf(false)) { false }

        assertEquals(listOf(true), awake.take(1).toList())
    }

    @Test
    fun waitsForTheStreamBeforeFollowingViewers() = runBlocking {
        val told = mutableListOf<Boolean>()

        withTimeoutOrNull(100.milliseconds) { cameraAwake(MutableStateFlow(null), flowOf(false)) { false }.collect { told += it } }

        assertEquals(listOf(true), told)
    }

    @Test
    fun sleepsAsSoonAsItStreamsWithNobodyWatching() = runBlocking {
        assertEquals(listOf(true, false), cameraAwake(flowOf(mode), emptyFlow()) { false }.toList())
    }

    @Test
    fun keepsRunningOnceItStreamsForAViewerAlreadyThere() = runBlocking {
        assertEquals(listOf(true), cameraAwake(flowOf(mode), flowOf(true)) { true }.toList())
    }

    @Test
    fun followsViewersOnceItStreams() = runBlocking {
        assertEquals(listOf(true, false, true), cameraAwake(flowOf(mode), flowOf(false, true)) { true }.toList())
    }
}
