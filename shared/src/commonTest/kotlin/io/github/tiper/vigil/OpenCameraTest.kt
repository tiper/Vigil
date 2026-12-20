package io.github.tiper.vigil

import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.navigation.Route
import kotlin.test.Test
import kotlin.test.assertEquals

class OpenCameraTest {
    private val door = CameraId("door")
    private val porch = CameraId("porch")

    private fun stack(vararg routes: Route) = mutableListOf(*routes).apply { openCamera(door) }

    @Test
    fun aViewerOnTopIsReplaced() {
        assertEquals(listOf(Route.CameraList, Route.CameraViewer(door)), stack(Route.CameraList, Route.CameraViewer(porch, touring = true)))
    }

    @Test
    fun aViewerOfTheSameCameraFurtherDownGoes() {
        // An alert for the camera being edited from its viewer: one viewer, not two with one key.
        assertEquals(
            listOf(Route.CameraList, Route.CameraEditor(door), Route.CameraViewer(door)),
            stack(Route.CameraList, Route.CameraViewer(door), Route.CameraEditor(door)),
        )
    }

    @Test
    fun anotherCamerasViewerFurtherDownStays() {
        assertEquals(
            listOf(Route.CameraList, Route.CameraViewer(porch), Route.Recordings(porch), Route.CameraViewer(door)),
            stack(Route.CameraList, Route.CameraViewer(porch), Route.Recordings(porch)),
        )
    }

    @Test
    fun watchingLiveFromAnEventGoesBackToTheViewerItOpenedFrom() {
        val event = Route.MotionEvents(door, event = "42")
        val stack = mutableListOf(Route.CameraList, Route.CameraViewer(door), event).apply { watchLive(event, door) }
        assertEquals(listOf(Route.CameraList, Route.CameraViewer(door)), stack)
    }

    @Test
    fun watchingLiveFromTheLogOpensTheViewerOnTop() {
        val log = Route.MotionEvents()
        val stack = mutableListOf(Route.CameraList, log).apply { watchLive(log, door) }
        assertEquals(listOf(Route.CameraList, log, Route.CameraViewer(door)), stack)
    }

    @Test
    fun aSecondTapOnWatchLiveDoesNothing() {
        val log = Route.MotionEvents()
        val stack = mutableListOf(Route.CameraList, log).apply {
            watchLive(log, door)
            watchLive(log, porch)
        }
        assertEquals(listOf(Route.CameraList, log, Route.CameraViewer(door)), stack)
    }

    @Test
    fun aSecondTapOnBackClosesNothingMore() {
        val viewer = Route.CameraViewer(door)
        val stack = mutableListOf(Route.CameraList, viewer).apply {
            close(viewer)
            close(viewer)
        }
        assertEquals(listOf<Route>(Route.CameraList), stack)
    }

    @Test
    fun aFoundCameraOnceSavedClosesTheSearchToo() {
        val editor = Route.CameraEditor(cameraId = null)
        val stack = mutableListOf(Route.CameraList, Route.OnvifSetup, editor).apply { closeSaved(editor) }
        assertEquals(listOf<Route>(Route.CameraList), stack)
    }

    @Test
    fun aClosingViewerDoesntOpenAnotherCamera() {
        val viewer = Route.CameraViewer(CameraId("a"))
        val closing = mutableListOf<Route>(Route.CameraList).apply { switchCamera(viewer, CameraId("b"), touring = true, pictureAlone = false) }
        assertEquals(listOf<Route>(Route.CameraList), closing)

        val showing = mutableListOf(Route.CameraList, viewer).apply { switchCamera(viewer, CameraId("b"), touring = false, pictureAlone = false) }
        assertEquals(listOf(Route.CameraList, Route.CameraViewer(CameraId("b"))), showing)
    }
}
