package io.github.tiper.vigil.feature.cameras.list

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.GridLayout
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.domain.model.alerting
import io.github.tiper.vigil.domain.model.forPreview
import io.github.tiper.vigil.domain.usecase.DeleteCameraUseCase
import io.github.tiper.vigil.domain.usecase.HearsSoundUseCase
import io.github.tiper.vigil.domain.usecase.MoveCameraUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraFeedUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraWallUseCase
import io.github.tiper.vigil.domain.usecase.ObservePreviewStatsUseCase
import io.github.tiper.vigil.domain.usecase.ObserveUnseenMotionEventsUseCase
import io.github.tiper.vigil.domain.usecase.SelectGroupUseCase
import io.github.tiper.vigil.domain.usecase.SetGridLayoutUseCase
import io.github.tiper.vigil.domain.usecase.SetSoundAlertsUseCase
import io.github.tiper.vigil.ui.launchCatching
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class CameraListViewModel(
    observeCameraWall: ObserveCameraWallUseCase,
    private val observeCameraFeed: ObserveCameraFeedUseCase,
    private val deleteCamera: DeleteCameraUseCase,
    private val moveCamera: MoveCameraUseCase,
    private val setGridLayout: SetGridLayoutUseCase,
    private val selectGroup: SelectGroupUseCase,
    private val observePreviewStats: ObservePreviewStatsUseCase,
    observeUnseenEvents: ObserveUnseenMotionEventsUseCase,
    hearsSound: HearsSoundUseCase,
    private val setSoundAlerts: SetSoundAlertsUseCase,
) : ViewModel() {
    private val hears = hearsSound()


    private val wall = observeCameraWall().shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    val state: StateFlow<CameraListUiState> = wall
        .map { wall ->
            CameraListUiState.Loaded(
                cameras = wall.cameras,
                groups = wall.groups,
                selectedGroup = wall.settings.group,
                layout = wall.settings.layout,
                // Only what sends sound can be heard: RTSP cameras, on a device that can listen.
                soundAlerts = if (hears) {
                    wall.cameras.filter { it.source is StreamSource.Rtsp }
                        .associate { it.id to (wall.settings.alerting(it).motion.sound != null) }
                } else {
                    emptyMap()
                },
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CameraListUiState.Loading)

    /** Motion events that haven't been looked at yet. */
    val unseenEvents: StateFlow<Int> = observeUnseenEvents().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    fun feed(camera: Camera): Flow<CameraFeed> = observeCameraFeed(camera.forPreview())

    /** [camera]'s stream stats while the setting is on, otherwise `null`. */
    fun stats(camera: Camera): Flow<StreamStats?> = observePreviewStats(camera)

    fun delete(id: CameraId) {
        launchCatching { deleteCamera(id) }
    }

    fun move(id: CameraId, direction: MoveCameraUseCase.Direction) {
        val visible = (state.value as? CameraListUiState.Loaded)?.cameras?.map { it.id } ?: return
        launchCatching { moveCamera(id, direction, visible) }
    }

    fun place(id: CameraId, index: Int) {
        val visible = (state.value as? CameraListUiState.Loaded)?.cameras?.map { it.id } ?: return
        launchCatching { moveCamera(id, index, visible) }
    }

    /** Subscribes this device to what [camera] hears, or unsubscribes it; no other device is touched. */
    fun setSoundAlerts(camera: Camera, on: Boolean) {
        launchCatching { setSoundAlerts.invoke(camera, on) }
    }

    fun setLayout(layout: GridLayout) {
        launchCatching { setGridLayout(layout) }
    }

    fun selectGroup(group: String?) {
        launchCatching { selectGroup.invoke(group) }
    }
}

sealed interface CameraListUiState {
    data object Loading : CameraListUiState

    data class Loaded(
        val cameras: List<Camera>,
        val groups: List<String>,
        val selectedGroup: String?,
        val layout: GridLayout,
        /** Whether this device is subscribed to each camera's sound alerts, for the cameras it can hear. */
        val soundAlerts: Map<CameraId, Boolean> = emptyMap(),
    ) : CameraListUiState
}
