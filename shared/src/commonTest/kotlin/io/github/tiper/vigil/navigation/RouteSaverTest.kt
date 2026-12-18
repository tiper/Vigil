package io.github.tiper.vigil.navigation

import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.feature.cameras.editor.EditorFold
import kotlin.test.Test
import kotlin.test.assertEquals

class RouteSaverTest {
    @Test
    fun everyRouteComesBackAsItWas() {
        val routes = listOf(
            Route.CameraList,
            Route.CameraWall,
            Route.CameraEditor(null),
            Route.CameraEditor(CameraId("door")),
            Route.CameraEditor(null, DiscoveredDevice("rtsp://192.0.2.220:8554", name = "Redmi 7A")),
            Route.CameraEditor(null, DiscoveredDevice("http://192.0.2.5/onvif/device_service", name = null, hardware = "C200")),
            Route.CameraViewer(CameraId("door")),
            Route.CameraViewer(CameraId("door"), touring = true),
            Route.CameraViewer(CameraId("door"), pictureAlone = true),
            Route.CameraViewer(CameraId("door"), touring = true, pictureAlone = true),
            Route.Recordings(CameraId("door")),
            Route.CameraEditor(CameraId("door"), at = EditorFold.Recording),
            Route.Recordings(CameraId("door"), at = 1_800_000_000_000),
            Route.OnvifSetup,
            Route.MotionEvents(),
            Route.MotionEvents(CameraId("door")),
            Route.MotionEvents(CameraId("door"), event = "42"),
            Route.Settings,
            Route.Sync,
            Route.AppLock,
            Route.DeviceCamera,
        )
        assertEquals(routes, routes.map { decodeRoute(encodeRoute(it)) })
    }

    @Test
    fun whatCantBeReadIsLeftOut() {
        assertEquals(null, decodeRoute(listOf("Gone")))
        assertEquals(null, decodeRoute(emptyList()))
    }
}
