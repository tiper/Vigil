package io.github.tiper.vigil.notifications

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.MotionEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The camera whose picture floats in a small window, if one does: there's no room in it to tell of motion. */
@Inject
@SingleIn(AppScope::class)
class SmallPicture {
    private val _camera = MutableStateFlow<CameraId?>(null)
    val camera: StateFlow<CameraId?> = _camera.asStateFlow()

    /** [camera]'s picture shrank to the small window, or isn't in it any more. */
    fun report(camera: CameraId, isSmall: Boolean) {
        // Another camera may have taken its place already.
        if (isSmall) _camera.value = camera else _camera.compareAndSet(camera, null)
    }

    /**
     * Whether [event] is worth a notification, given whether Vigil is [inFront] of the user to say it itself.
     *
     * @param onScreen whether any of Vigil is to be seen. A small window that's closed, or behind a screen that's
     *   off, may not have been reported gone, and nobody is looking at it.
     */
    fun worthNotifying(event: MotionEvent, inFront: Boolean, onScreen: Boolean = true): Boolean = when (val small = camera.value.takeIf { onScreen }) {
        null -> !inFront
        else -> small != event.cameraId
    }
}
