package io.github.tiper.vigil.feature.motion

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.model.SavedMedia
import io.github.tiper.vigil.domain.motion.Happening
import io.github.tiper.vigil.domain.usecase.DeleteMotionClipsUseCase
import io.github.tiper.vigil.domain.usecase.GetMotionEventPictureUseCase
import io.github.tiper.vigil.domain.usecase.MarkMotionEventsSeenUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCamerasUseCase
import io.github.tiper.vigil.domain.usecase.ObserveFootageUseCase
import io.github.tiper.vigil.domain.usecase.ObserveMotionEventsUseCase
import io.github.tiper.vigil.domain.usecase.PlayMotionClipUseCase
import io.github.tiper.vigil.domain.usecase.RemoveMotionEventUseCase
import io.github.tiper.vigil.domain.usecase.RemoveMotionEventsUseCase
import io.github.tiper.vigil.domain.usecase.RestoreMotionEventsUseCase
import io.github.tiper.vigil.domain.usecase.SaveMotionEventPictureUseCase
import io.github.tiper.vigil.ui.launchCatching
import io.github.tiper.vigil.ui.time.currentTimeZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Which of the log's events to show; `null` is all of them. */
internal data class EventFilters(val camera: CameraId? = null, val kind: Detection? = null) {
    fun of(events: List<MotionEvent>): List<MotionEvent> =
        events.filter { (camera == null || it.cameraId == camera) && (kind == null || it.detection == kind) }

    /**
     * These filters, without the ones that leave nothing of [events] to show: that would be a
     * blank screen with nothing on it to explain why. The kind goes first, then the camera.
     */
    fun matching(events: List<MotionEvent>): EventFilters = when {
        this == EventFilters() || of(events).isNotEmpty() -> this
        kind != null -> copy(kind = null).matching(events)
        else -> EventFilters()
    }
}

/** The motion log as the screen shows it. */
internal data class MotionEventsUiState(
    /** Everything in the log, newest first. `null` until loaded. */
    val events: List<MotionEvent>? = null,
    val filters: EventFilters = EventFilters(),
    /** What the filters leave of [events]. */
    val shown: List<MotionEvent> = emptyList(),
    /** [shown], a day at a time. */
    val days: List<EventDay> = emptyList(),
)

/** The motion event log: what's in it, which of it is shown, and taking events out of it. */
@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class)
class MotionEventsViewModel(
    observeEvents: ObserveMotionEventsUseCase,
    observeCameras: ObserveCamerasUseCase,
    private val markSeen: MarkMotionEventsSeenUseCase,
    private val getPicture: GetMotionEventPictureUseCase,
    private val removeEvent: RemoveMotionEventUseCase,
    private val removeEvents: RemoveMotionEventsUseCase,
    private val restoreEvents: RestoreMotionEventsUseCase,
    private val deleteClips: DeleteMotionClipsUseCase,
    private val playClip: PlayMotionClipUseCase,
    private val savePicture: SaveMotionEventPictureUseCase,
    private val observeFootage: ObserveFootageUseCase,
    private val appScope: CoroutineScope,
) : ViewModel() {

    private val chosen = MutableStateFlow(EventFilters())

    internal val state: StateFlow<MotionEventsUiState> = combine(
        observeEvents(),
        chosen,
    ) { events, chosen ->
        // Dropped for good, as a tap would: an event arriving later doesn't bring a filter back.
        // Only over what it was worked out from: a tap in the meantime stays, and comes through here next.
        val filters = chosen.matching(events)
        this.chosen.compareAndSet(chosen, filters)
        val shown = filters.of(events)
        MotionEventsUiState(events, filters, shown, groupByDay(shown, currentTimeZone()))
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), MotionEventsUiState())

    /** The cameras still here: an event can outlive its camera. */
    val cameras: StateFlow<Set<CameraId>> = observeCameras()
        .map { cameras -> cameras.mapTo(mutableSetOf()) { it.id } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** The events are on screen. */
    fun seen() {
        launchCatching { markSeen() }
    }

    /** Shows [camera]'s events alone; `null` for every camera's. */
    fun showCamera(camera: CameraId?) = chosen.update { it.copy(camera = camera) }

    /** Shows one [kind] of event alone; `null`, or the kind already chosen, for every kind. */
    fun showKind(kind: Detection?) = chosen.update { it.copy(kind = kind.takeIf { asked -> asked != it.kind }) }

    /** Puts back the filters the screen saved, after the app was closed underneath it. */
    internal fun restoreFilters(saved: EventFilters) {
        chosen.value = saved
    }

    /** Whether this device recorded [event]'s camera when it happened. */
    fun isRecorded(event: MotionEvent): Flow<Boolean> = observeFootage(event.cameraId).map { event.at in it }.distinctUntilChanged()

    suspend fun picture(event: MotionEvent): ByteArray? = getPicture(event)

    /** @return what was removed, to give to [settle]; nothing if it couldn't be. */
    suspend fun remove(event: MotionEvent): List<MotionEvent> = catching { listOfNotNull(removeEvent(event.id)) }.getOrDefault(emptyList())

    /** Removes a row of the log: everything it stands for. @return as [remove]. */
    suspend fun remove(happening: Happening): List<MotionEvent> =
        catching { removeEvents(happening.events.mapTo(HashSet()) { it.id }) }.getOrDefault(emptyList())

    /** Removes the events on screen. @return as [remove]. */
    suspend fun clearShown(): List<MotionEvent> =
        catching { removeEvents(state.value.shown.mapTo(HashSet()) { it.id }) }.getOrDefault(emptyList())

    /**
     * Ends a removal: [undone] puts the events back, otherwise their clips go too. Runs in the
     * app's scope, not this one's: the screen can go while it's offering to undo, and this with it.
     */
    fun settle(removed: List<MotionEvent>, undone: Boolean) {
        appScope.launch {
            catching { if (undone) restoreEvents(removed) else deleteClips(removed) }.onFailure { Diagnostics.problem(it, "ui") }
        }
    }

    /** @return whether it's playing. */
    suspend fun play(event: MotionEvent): Boolean = playClip(event)

    /** @return where it went; `null` if it couldn't be saved. */
    suspend fun save(event: MotionEvent): SavedMedia? = catching { savePicture(event) }.getOrNull()
}
