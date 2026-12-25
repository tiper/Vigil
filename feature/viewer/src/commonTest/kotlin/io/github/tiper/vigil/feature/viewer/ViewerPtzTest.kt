package io.github.tiper.vigil.feature.viewer

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.domain.model.Rotation
import io.github.tiper.vigil.domain.usecase.PtzUseCase
import io.github.tiper.vigil.testing.FakeOnvif
import io.github.tiper.vigil.testing.FakeWebPtz
import io.github.tiper.vigil.testing.camera
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Turning a camera that's edited, here or on a synced device, while it's on screen. */
@OptIn(ExperimentalCoroutinesApi::class)
class ViewerPtzTest {
    private val onvif = FakeOnvif()
    private val before = turning("192.0.2.5", "old")
    private val after = turning("192.0.2.9", "new")
    private val shown = MutableStateFlow(before)
    private val box = IntSize(1600, 900)

    private fun turning(host: String, password: String) = camera("a").copy(
        onvif = OnvifBinding("http://$host/onvif/device_service", "main", supportsPtz = true),
        credentials = Credentials("viewer", password),
    )

    private fun TestScope.ptz() = ViewerPtz(backgroundScope, PtzUseCase(onvif, FakeWebPtz()), shown, flowOf(true)) { shown.value }

    private fun Camera.told(velocity: PtzVelocity?) = FakeOnvif.Turn(onvif!!, credentials, velocity)

    private fun TestScope.dragRight(ptz: ViewerPtz) {
        ptz.dragPicture(Offset(800f, 0f), box)
        runCurrent()
    }

    @Test
    fun draggingThePictureTurnsTheCameraAsItIsNow() = runTest {
        val ptz = ptz()
        dragRight(ptz)
        shown.value = after
        dragRight(ptz)
        val left = PtzVelocity(pan = -0.175f)
        assertEquals(listOf(before.told(left), after.told(left)), onvif.turns)
    }

    @Test
    fun centringAPointTurnsTheCameraAsItIsNow() = runTest {
        val ptz = ptz()
        dragRight(ptz)
        shown.value = after
        ptz.centre(Offset(1200f, 450f), box)
        runCurrent()
        assertEquals(after.onvif, onvif.turns.last().binding)
        assertEquals(after.credentials, onvif.turns.last().credentials)
    }

    /** The rest of a drag waits for the turn before it, and Rotate can be pressed in that time. */
    @Test
    fun aDragGoesTheWayThePictureShowedWhenItWasMade() = runTest {
        onvif.steps = false
        val ptz = ptz()
        dragRight(ptz)
        dragRight(ptz)
        shown.value = before.copy(orientation = PictureOrientation(Rotation.Half))
        advanceTimeBy(10_000)
        assertEquals(listOf(-1f, -1f), onvif.turns.mapNotNull { it.velocity?.pan })
    }

    @Test
    fun dragsWaitingFromBeforeAndAfterARotationEachGoTheirWay() = runTest {
        onvif.steps = false
        val ptz = ptz()
        dragRight(ptz)
        dragRight(ptz)
        shown.value = before.copy(orientation = PictureOrientation(Rotation.Half))
        dragRight(ptz)
        advanceTimeBy(10_000)
        assertEquals(listOf(-1f, -1f, 1f), onvif.turns.mapNotNull { it.velocity?.pan })
    }

    @Test
    fun aDragMadeWhileAPointIsCentredFollowsIt() = runTest {
        onvif.steps = false
        val ptz = ptz()
        ptz.centre(Offset(1200f, 450f), box)
        runCurrent()
        dragRight(ptz)
        advanceTimeBy(10_000)
        assertEquals(listOf(1f, -1f), onvif.turns.mapNotNull { it.velocity?.pan })
    }

    /** It waits for the turn before it, and the camera can be edited or rotated in that time. */
    @Test
    fun centringAPointPickedBeforeAnEditTurnsTheCameraAsItIsNow() = runTest {
        onvif.steps = false
        val ptz = ptz()
        dragRight(ptz)
        ptz.centre(Offset(1200f, 450f), box)
        runCurrent()
        onvif.steps = true
        shown.value = after.copy(orientation = PictureOrientation(Rotation.Half))
        advanceTimeBy(5_000)
        // The way it was in the picture it was picked in.
        assertEquals(after.told(PtzVelocity(pan = 0.0875f)), onvif.turns.last())
    }

    @Test
    fun draggingAPictureTurnedMeanwhileGoesTheWayItShows() = runTest {
        val ptz = ptz()
        dragRight(ptz)
        shown.value = before.copy(orientation = PictureOrientation(Rotation.Half))
        dragRight(ptz)
        assertEquals(listOf(-0.175f, 0.175f), onvif.turns.map { it.velocity?.pan })
    }

    /** What a camera can't do is asked once, until it may be another camera. */
    @Test
    fun aCameraThatCantStepIsAskedAgainOnlyOnceItMayBeAnother() = runTest {
        onvif.steps = false
        val ptz = ptz()
        dragRight(ptz)
        advanceTimeBy(5_000)
        onvif.steps = true
        shown.value = before.copy(name = "Porch")
        dragRight(ptz)
        advanceTimeBy(5_000)
        assertEquals(2, onvif.turns.count { it.velocity == null })

        shown.value = after
        dragRight(ptz)
        assertEquals(after.told(PtzVelocity(pan = -0.175f)), onvif.turns.last())
    }

    @Test
    fun theCameraDraggedIsTheOneStopped() = runTest {
        onvif.steps = false
        val ptz = ptz()
        dragRight(ptz)
        shown.value = after
        advanceTimeBy(5_000)
        assertEquals(listOf(before.told(PtzVelocity(pan = -1f)), before.told(null)), onvif.turns)
    }

    @Test
    fun theCameraMovedByAButtonIsTheOneStopped() = runTest {
        val ptz = ptz()
        val right = PtzVelocity(pan = 1f)
        ptz.move(right)
        runCurrent()
        shown.value = after
        ptz.stopMoving()
        runCurrent()
        ptz.move(right)
        ptz.stopMoving()
        runCurrent()
        assertEquals(listOf(before.told(right), before.told(null), after.told(null)), onvif.turns)
    }

    @Test
    fun savedPositionsGoWithTheCameraTheyWereSavedOn() = runTest {
        val door = PtzPreset("1", "Door")
        val gate = PtzPreset("1", "Gate")
        val answer = CompletableDeferred<Unit>()
        onvif.saved = { binding, credentials ->
            when (binding to credentials) {
                before.onvif to before.credentials -> listOf(door)
                after.onvif to after.credentials -> answer.await().let { listOf(gate) }
                else -> error("Refused")
            }
        }
        val ptz = ptz()
        backgroundScope.launch { ptz.presets.collect {} }
        runCurrent()
        assertEquals(listOf(door), ptz.presets.value)

        shown.value = after
        runCurrent()
        assertTrue(ptz.presets.value.isEmpty())
        answer.complete(Unit)
        runCurrent()
        assertEquals(listOf(gate), ptz.presets.value)
    }

    /** Emptying the list would close it, or make it flicker. */
    @Test
    fun savedPositionsStayWhileTheSameCameraIsAskedAgain() = runTest {
        val door = PtzPreset("1", "Door")
        onvif.saved = { _, _ -> listOf(door) }
        val ptz = ptz()
        val seen = mutableListOf<List<PtzPreset>>()
        val watching = backgroundScope.launch { ptz.presets.collect { seen += it } }
        runCurrent()
        ptz.savePreset("Gate")
        shown.value = before.copy(name = "Porch")
        runCurrent()
        // Another screen was open for a while.
        watching.cancel()
        advanceTimeBy(6_000)
        backgroundScope.launch { ptz.presets.collect { seen += it } }
        runCurrent()
        assertEquals(listOf(emptyList(), listOf(door), listOf(door)), seen)
    }
}
