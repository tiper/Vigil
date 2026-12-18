package io.github.tiper.vigil.navigation

import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.feature.cameras.editor.EditorFold

internal sealed interface Route {
    data object CameraList : Route

    /** Fullscreen grid of the cameras in the current group. */
    data object CameraWall : Route

    /** [cameraId] is `null` when adding a new camera; [found], one the scan found, to start from; [at], the part to open. */
    data class CameraEditor(val cameraId: CameraId?, val found: DiscoveredDevice? = null, val at: EditorFold? = null) : Route

    /** [touring]: moving on to the next camera every little while. [pictureAlone]: opens with the controls away. */
    data class CameraViewer(val cameraId: CameraId, val touring: Boolean = false, val pictureAlone: Boolean = false) : Route

    /** What [cameraId] was recorded doing, on a timeline, from the moment [at], in milliseconds since 1970, or the latest. */
    data class Recordings(val cameraId: CameraId, val at: Long? = null) : Route

    data object OnvifSetup : Route

    /** The log, starting with one [camera]'s events, and with one [event] open. */
    data class MotionEvents(val camera: CameraId? = null, val event: String? = null) : Route

    data object Settings : Route

    /** Pairing with other devices to share cameras. */
    data object Sync : Route

    data object AppLock : Route

    /** Using this device as a camera. */
    data object DeviceCamera : Route
}
