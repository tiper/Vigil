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
}
