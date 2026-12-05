package io.github.tiper.vigil.navigation

import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.DiscoveredDevice

internal sealed interface Route {
    data object CameraList : Route

    /** Fullscreen grid of the cameras in the current group. */
    data object CameraWall : Route

    /** [cameraId] is `null` when adding a new camera; [found], one the scan found, to start from. */
    data class CameraEditor(val cameraId: CameraId?, val found: DiscoveredDevice? = null) : Route

    /** [touring]: moving on to the next camera every little while. */
    data class CameraViewer(val cameraId: CameraId, val touring: Boolean = false) : Route

    /** What [cameraId] was recorded doing, on a timeline. */
    data class Recordings(val cameraId: CameraId) : Route

    data object OnvifSetup : Route

    data object MotionEvents : Route

    data object Settings : Route

    /** Pairing with other devices to share cameras. */
    data object Sync : Route

    data object AppLock : Route

    /** Using this device as a camera. */
    data object DeviceCamera : Route
}
