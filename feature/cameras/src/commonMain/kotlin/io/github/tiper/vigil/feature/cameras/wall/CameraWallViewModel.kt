package io.github.tiper.vigil.feature.cameras.wall

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.domain.model.forPreview
import io.github.tiper.vigil.domain.usecase.ObserveCameraFeedUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraWallUseCase
import io.github.tiper.vigil.domain.usecase.ObserveMotionAlertsUseCase
import io.github.tiper.vigil.domain.usecase.ObservePreviewStatsUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class CameraWallViewModel(
    observeCameraWall: ObserveCameraWallUseCase,
    private val observeCameraFeed: ObserveCameraFeedUseCase,
    private val observePreviewStats: ObservePreviewStatsUseCase,
    private val observeMotionAlerts: ObserveMotionAlertsUseCase,
) : ViewModel() {

    private val wall = observeCameraWall().shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    /** Cameras split into full-screen pages; `null` while loading. */
    val pages: StateFlow<List<List<Camera>>?> = wall
        .map { wall ->
            val perPage = wall.settings.layout.camerasPerPage(wall.cameras.size)
            wall.cameras.chunked(perPage)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun feed(camera: Camera): Flow<CameraFeed> = observeCameraFeed(camera.forPreview())

    /** Whenever [camera] alerts. */
    fun alerts(camera: Camera): Flow<MotionEvent> = observeMotionAlerts().filter { it.cameraId == camera.id }

    /** [camera]'s stream stats while the setting is on, otherwise `null`. */
    fun stats(camera: Camera): Flow<StreamStats?> = observePreviewStats(camera)
}
