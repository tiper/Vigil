package io.github.tiper.vigil.navigation

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.snapshots.SnapshotStateList
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.feature.cameras.editor.EditorFold

/**
 * Keeps the screens open through Android rebuilding the app while it's in the background, as
 * it may to free memory: the user comes back where they were, not to the camera list.
 */
internal val BackStackSaver: Saver<SnapshotStateList<Route>, Any> = listSaver(
    save = { stack -> stack.map(::encodeRoute) },
    restore = { saved ->
        val routes = saved.mapNotNull(::decodeRoute)
        mutableStateListOf<Route>().apply { addAll(routes.ifEmpty { listOf(Route.CameraList) }) }
    },
)

/** [route] as texts, which every platform can keep. */
internal fun encodeRoute(route: Route): List<String?> = when (route) {
    Route.CameraList -> listOf("CameraList")
    Route.CameraWall -> listOf("CameraWall")
    is Route.CameraEditor -> listOf("CameraEditor", route.cameraId?.value, route.found?.url, route.found?.name, route.found?.hardware, route.at?.name)
    is Route.CameraViewer -> listOf("CameraViewer", route.cameraId.value, route.touring.toString(), route.pictureAlone.toString())
    is Route.Recordings -> listOf("Recordings", route.cameraId.value, route.at?.toString())
    Route.OnvifSetup -> listOf("OnvifSetup")
    is Route.MotionEvents -> listOf("MotionEvents", route.camera?.value, route.event)
    Route.Settings -> listOf("Settings")
    Route.Sync -> listOf("Sync")
    Route.AppLock -> listOf("AppLock")
    Route.DeviceCamera -> listOf("DeviceCamera")
}

/** The route [saved] by [encodeRoute], or `null` if it isn't one, as after an update renames them. */
internal fun decodeRoute(saved: List<String?>): Route? {
    fun at(index: Int) = saved.getOrNull(index)
    return when (at(0)) {
        "CameraList" -> Route.CameraList
        "CameraWall" -> Route.CameraWall
        "CameraEditor" -> Route.CameraEditor(at(1)?.let(::CameraId), at(2)?.let { DiscoveredDevice(it, name = at(3), hardware = at(4)) }, EditorFold.entries.firstOrNull { it.name == at(5) })
        "CameraViewer" -> Route.CameraViewer(CameraId(at(1) ?: return null), touring = at(2) == "true", pictureAlone = at(3) == "true")
        "Recordings" -> Route.Recordings(CameraId(at(1) ?: return null), at(2)?.toLongOrNull())
        "OnvifSetup" -> Route.OnvifSetup
        "MotionEvents" -> Route.MotionEvents(at(1)?.let(::CameraId), at(2))
        "Settings" -> Route.Settings
        "Sync" -> Route.Sync
        "AppLock" -> Route.AppLock
        "DeviceCamera" -> Route.DeviceCamera
        else -> null
    }
}
