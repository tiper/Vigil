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
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.domain.model.alerting
import io.github.tiper.vigil.domain.model.forPreview
import io.github.tiper.vigil.domain.usecase.DeleteCameraUseCase
import io.github.tiper.vigil.domain.usecase.HearsSoundUseCase
import io.github.tiper.vigil.domain.usecase.MoveCameraUseCase
import io.github.tiper.vigil.domain.usecase.MoveGroupUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraFeedUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraWallUseCase
import io.github.tiper.vigil.domain.usecase.ObserveMotionEventsUseCase
import io.github.tiper.vigil.domain.usecase.ObservePreviewStatsUseCase
import io.github.tiper.vigil.domain.usecase.SelectGroupUseCase
import io.github.tiper.vigil.domain.usecase.SetGridLayoutUseCase
import io.github.tiper.vigil.domain.usecase.SetSoundAlertsUseCase
import io.github.tiper.vigil.feature.cameras.ChangeFailure
import io.github.tiper.vigil.ui.launchCatching
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn

@OptIn(ExperimentalTime::class)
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
    private val moveGroup: MoveGroupUseCase,
    private val observePreviewStats: ObservePreviewStatsUseCase,
    observeEvents: ObserveMotionEventsUseCase,
    hearsSound: HearsSoundUseCase,
    private val setSoundAlerts: SetSoundAlertsUseCase,
) : ViewModel() {
    private val hears = hearsSound()
    private val reach = NetworkReach()

    private val wall = observeCameraWall().shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), replay = 1)

    /** What each camera saw last, while that's recent. Looked at again now and then, as it stops being. */
    private val lastSeen = combine(observeEvents(), ticks()) { events, _ -> lastSeen(events, Clock.System.now()) }
        .distinctUntilChanged()
        .flowOn(Dispatchers.Default)
        // The cameras needn't wait for the log, and coming back to them finds what was last said.
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val state: StateFlow<CameraListUiState> = combine(wall, lastSeen) { wall, lastSeen ->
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
            lastSeen = lastSeen,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CameraListUiState.Loading)

    /** The networks this device isn't on, whose cameras on screen don't answer, like `192.168.1.x`. */
    val networksOutOfReach: StateFlow<List<String>> = reach.outOfReach.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun feed(camera: Camera): Flow<CameraFeed> = camera.forPreview().let { reach.watch(it, observeCameraFeed(it)) }

    /** [camera]'s stream stats while the setting is on, otherwise `null`. */
    fun stats(camera: Camera): Flow<StreamStats?> = observePreviewStats(camera)

    private val _failures = Channel<ChangeFailure>(Channel.CONFLATED)

    /** What couldn't be stored, to say so. */
    val failures: Flow<ChangeFailure> = _failures.receiveAsFlow()

    fun delete(id: CameraId) {
        launchCatching(onFailure = { _failures.trySend(ChangeFailure.NotDeleted) }) { deleteCamera(id) }
    }

    fun move(id: CameraId, direction: MoveCameraUseCase.Direction) {
        val visible = (state.value as? CameraListUiState.Loaded)?.cameras?.map { it.id } ?: return
        change { moveCamera(id, direction, visible) }
    }

    /** @param onNotSaved puts the camera back where it was, on the screen. */
    fun place(id: CameraId, index: Int, onNotSaved: () -> Unit) {
        val visible = (state.value as? CameraListUiState.Loaded)?.cameras?.map { it.id } ?: return
        change(onNotSaved) { moveCamera(id, index, visible) }
    }

    /** Subscribes this device to what [camera] hears, or unsubscribes it; no other device is touched. */
    fun setSoundAlerts(camera: Camera, on: Boolean) {
        change { setSoundAlerts.invoke(camera, on) }
    }

    fun setLayout(layout: GridLayout) {
        change { setGridLayout(layout) }
    }

    fun selectGroup(group: String?) {
        change { selectGroup.invoke(group) }
    }

    /** @param onNotSaved puts the group back where it was, on the screen. */
    fun placeGroup(group: String, index: Int, onNotSaved: () -> Unit) {
        change(onNotSaved) { moveGroup(group, index) }
    }

    private fun change(onNotSaved: () -> Unit = {}, block: suspend () -> Unit) {
        launchCatching(
            onFailure = {
                onNotSaved()
                _failures.trySend(ChangeFailure.NotSaved)
            },
        ) { block() }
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
        val lastSeen: Map<CameraId, MotionEvent> = emptyMap(),
    ) : CameraListUiState
}

/** The newest of [events] for each camera, leaving out what's too old for its time alone to say when it was. */
@OptIn(ExperimentalTime::class)
internal fun lastSeen(events: List<MotionEvent>, now: Instant): Map<CameraId, MotionEvent> =
    events.filter { now - it.at < RECENT }.groupBy { it.cameraId }.mapValues { (_, seen) -> seen.maxBy { it.at } }

private fun ticks(): Flow<Unit> = flow {
    while (true) {
        emit(Unit)
        delay(10.minutes)
    }
}

private val RECENT = 12.hours
