package io.github.tiper.vigil.feature.viewer

import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraInfo
import io.github.tiper.vigil.domain.usecase.CameraInfoUseCase
import io.github.tiper.vigil.domain.usecase.RestartCameraUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * What the camera says about itself, its clock, and restarting it: what ONVIF cameras offer from
 * the viewer's menu.
 *
 * @param shown the camera on screen now.
 */
class ViewerInfo internal constructor(
    private val scope: CoroutineScope,
    private val useCase: CameraInfoUseCase,
    private val restartCamera: RestartCameraUseCase,
    private val messages: SendChannel<ViewerMessage>,
    private val shown: () -> Camera?,
) {
    fun canRestart(camera: Camera): Boolean = restartCamera.supports(camera)

    fun restart() {
        val camera = shown() ?: return
        scope.launch {
            messages.send(
                catching { restartCamera(camera) }.fold(onSuccess = { ViewerMessage.Restarting }, onFailure = { ViewerMessage.RestartFailed }),
            )
        }
    }

    fun canShow(camera: Camera): Boolean = useCase.supports(camera)

    private val _state = MutableStateFlow<CameraInfoState?>(null)

    /** What the camera says about itself, while that's open. */
    val state: StateFlow<CameraInfoState?> = _state.asStateFlow()

    private var job: Job? = null

    fun show() {
        val camera = shown() ?: return
        job?.cancel()
        _state.value = CameraInfoState.Loading
        job = scope.launch { _state.value = load(camera) }
    }

    fun hide() {
        job?.cancel()
        _state.value = null
    }

    /** Sets the camera's clock to ours, then reads it again to show it took. */
    fun setClock() {
        val camera = shown() ?: return
        val showing = _state.value as? CameraInfoState.Shown ?: return
        _state.value = showing.copy(settingClock = true, clockFailed = false)
        job?.cancel()
        job = scope.launch {
            val failed = catching { useCase.setClock(camera) }.isFailure
            val reloaded = load(camera) as? CameraInfoState.Shown ?: showing
            // Some cameras (Dafang Hacks) say yes and leave the clock as it was.
            _state.value = reloaded.copy(clockFailed = failed || reloaded.clockWrong)
        }
    }

    private suspend fun load(camera: Camera): CameraInfoState =
        catching { CameraInfoState.Shown(useCase(camera)) }.getOrDefault(CameraInfoState.Failed)
}

sealed interface CameraInfoState {
    data object Loading : CameraInfoState
    data object Failed : CameraInfoState
    data class Shown(val info: CameraInfo, val settingClock: Boolean = false, val clockFailed: Boolean = false) : CameraInfoState {
        val clockWrong: Boolean get() = info.clockOffset?.let { it.absoluteValue > CameraInfoUseCase.CLOCK_TOLERANCE } == true
    }
}
