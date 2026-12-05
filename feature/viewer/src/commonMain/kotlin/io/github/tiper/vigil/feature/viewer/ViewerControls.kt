package io.github.tiper.vigil.feature.viewer

import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraControls
import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.LightLevel
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import io.github.tiper.vigil.domain.model.stream
import io.github.tiper.vigil.domain.usecase.CameraControlsUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * What the camera lets Vigil change, such as a phone camera's light, lens and picture mode. A
 * change shows at once, and goes back if the camera turns it down.
 *
 * @param cameras the camera on screen, as it changes.
 * @param shown the camera on screen now.
 */
class ViewerControls internal constructor(
    private val scope: CoroutineScope,
    private val useCase: CameraControlsUseCase,
    cameras: Flow<Camera>,
    private val messages: SendChannel<ViewerMessage>,
    private val shown: () -> Camera?,
) {
    /** Asks the camera what it lets Vigil change again, as after changing its lens. */
    private val asked = MutableStateFlow(0)

    /** What the user last changed, until the camera answers again. */
    private val changed = MutableStateFlow<CameraControls?>(null)

    /** Nothing for most cameras. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<CameraControls> = cameras
        .distinctUntilChanged { a, b -> a.stream == b.stream }
        .combine(asked) { camera, _ -> camera }
        .mapLatest { camera ->
            changed.value = null
            catching { useCase.find(camera) }.getOrDefault(CameraControls.None)
        }
        .combine(changed) { found, changed -> changed ?: found }
        .stateIn(scope, SharingStarted.Lazily, CameraControls.None)

    /**
     * The light by the lens. A camera that can only switch its light on and off is toggled; one
     * that can dim it steps up through its brightnesses and then off again, so that the same
     * button both turns it on and keeps it from lighting the whole room at once.
     */
    fun toggleLight() {
        val on = state.value.light ?: return
        val level = state.value.lightLevel
        if (level == null) {
            change(state.value.copy(light = !on)) { camera -> useCase.light(camera, !on) }
            return
        }
        val next = if (on) level.brighter else LightLevel.Faint
        if (next == null) {
            change(state.value.copy(light = false)) { camera -> useCase.light(camera, false) }
        } else {
            change(state.value.copy(light = true, lightLevel = next)) { camera ->
                // Set before switching on, so it never shines at the brightness it last had.
                useCase.lightLevel(camera, next)
                if (!on) useCase.light(camera, true)
            }
        }
    }

    /** Streams from the camera's other lens. Its light may come or go with it. */
    fun switchLens() {
        val current = state.value.lens ?: return
        val lens = if (current == DeviceCameraLens.Back) DeviceCameraLens.Front else DeviceCameraLens.Back
        change(state.value.copy(lens = lens), askAgain = true) { camera -> useCase.lens(camera, lens) }
    }

    /** Has the camera stream in [mode], one it said it can. Viewers reconnect. */
    fun setMode(mode: DeviceCameraMode) {
        if (state.value.mode == null || state.value.mode == mode) return
        change(state.value.copy(mode = mode)) { camera -> useCase.mode(camera, mode) }
    }

    private fun change(to: CameraControls, askAgain: Boolean = false, send: suspend (Camera) -> Unit) {
        val camera = shown() ?: return
        val before = state.value
        changed.value = to
        scope.launch {
            catching {
                send(camera)
                if (askAgain) asked.update { it + 1 }
            }.onFailure {
                changed.value = before
                messages.send(ViewerMessage.ControlFailed)
            }
        }
    }
}
