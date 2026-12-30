package io.github.tiper.vigil.feature.recordings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactoryKey
import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.model.FootageTimeline
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.usecase.DeleteFootageUseCase
import io.github.tiper.vigil.domain.usecase.ExportFootageUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraUseCase
import io.github.tiper.vigil.domain.usecase.ObserveFootageUseCase
import io.github.tiper.vigil.domain.usecase.ObserveMotionEventsUseCase
import io.github.tiper.vigil.domain.usecase.ReadFootageUseCase
import io.github.tiper.vigil.domain.usecase.RecordingResult
import io.github.tiper.vigil.domain.usecase.RecordingResults
import io.github.tiper.vigil.ui.launchCatching
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@OptIn(ExperimentalTime::class)
data class RecordingsUiState(
    val camera: Camera? = null,
    /** `null` until the footage has been looked up. */
    val timeline: FootageTimeline? = null,
    /** This camera's motion events, oldest first. */
    val events: List<MotionEvent> = emptyList(),
    val playing: Boolean = false,
    val speed: Int = 1,
    /** A clip is being saved. */
    val saving: Boolean = false,
)

/** One camera's footage: where it is on the timeline, and playing it. */
@OptIn(ExperimentalTime::class, ExperimentalCoroutinesApi::class)
@AssistedInject
class RecordingsViewModel(
    @Assisted private val cameraId: CameraId,
    /** The event to open at; `null` for the last moments recorded. */
    @Assisted private val at: Instant?,
    observeCamera: ObserveCameraUseCase,
    private val observeFootage: ObserveFootageUseCase,
    observeEvents: ObserveMotionEventsUseCase,
    private val readFootage: ReadFootageUseCase,
    private val exportFootage: ExportFootageUseCase,
    private val deleteFootage: DeleteFootageUseCase,
    private val results: RecordingResults,
) : ViewModel() {
    private val timeline = MutableStateFlow<FootageTimeline?>(null)
    private val playback = MutableStateFlow<Playback?>(null)

    /** How many times something has been shown, to tell each apart. Before `init`, which may show something already. */
    private var shown = 0L

    /**
     * Which of those is the last picture before the event, shown paused while the recording the event is in isn't written yet.
     * Recording all the time, that's the one after, and the event plays once it's there, unless it's played or moved along the timeline first.
     */
    private var beforeEvent: Long? = null
    private val saving = MutableStateFlow(false)

    private val _position = MutableStateFlow<Instant?>(null)

    /** The moment on screen. It moves many times a second while playing, so it's kept apart from [state]. */
    val position: StateFlow<Instant?> = _position.asStateFlow()

    private val _isUnreadable = MutableStateFlow(false)

    /** Whether what was last asked for was recorded but can't be read. */
    val isUnreadable: StateFlow<Boolean> = _isUnreadable.asStateFlow()

    private val _sound = MutableSharedFlow<AudioChunk>(extraBufferCapacity = 64)

    /** The sound that goes with [picture], at normal speed, or faster when it comes late, as it does once [isCaughtUp]. */
    val sound: SharedFlow<AudioChunk> = _sound.asSharedFlow()

    val state: StateFlow<RecordingsUiState> = combine(
        observeCamera(cameraId),
        timeline,
        observeEvents().map { all -> all.filter { it.cameraId == cameraId }.sortedBy { it.at } },
        playback,
        saving,
    ) { camera, timeline, events, playback, saving ->
        RecordingsUiState(camera, timeline, events, playback?.playing == true, playback?.speed ?: 1, saving)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), RecordingsUiState())

    /** The footage as a live picture: whatever is watching it sees the moment asked for, each time it looks. */
    val picture: Flow<CameraFeed> = flow {
        // Looked at again after being away, it goes on from where it had got to.
        playback.update { it?.copy(from = _position.value ?: it.from) }
        emitAll(
            playback.transformLatest { playback ->
                if (playback == null) return@transformLatest
                // The picture may be read on another thread, which sees a change late: footage that's been left, as after
                // Delete all, mustn't move the screen back to it. So its changes are posted to the main thread, where what's
                // open changes: checked there in order, without the reading waiting, and dropped if the player is cancelled first.
                val current = { this@RecordingsViewModel.playback.value == playback }
                coroutineScope {
                    fun ifCurrent(act: () -> Unit) {
                        launch(Dispatchers.Main.immediate) { if (current()) act() }
                    }
                    emitAll(
                        playFootage(
                            playback,
                            timeline = { timeline.value ?: FootageTimeline(emptyList()) },
                            read = { segment, from -> readFootage(segment, from, follow = playback.playing) },
                            // The timeline is kept up to date on the main thread, which may not have got to a segment that has just
                            // begun by the time the one before it ends: playing would stop there.
                            latest = { observeFootage(cameraId).first() },
                            onPosition = {
                                ifCurrent {
                                    _position.value = it
                                    _isUnreadable.value = false
                                }
                            },
                            // Not on the main thread: sound mustn't wait, and a chunk or two of what was left does no harm.
                            onSound = { if (current()) _sound.tryEmit(it) },
                            // Not dropped with the player: when nobody is watching any more by then, it would play on when they're back.
                            onEnd = { viewModelScope.launch(Dispatchers.Main.immediate) { if (current()) pause() } },
                            // Noted only as it turns on: scrubbing tries again and again, and would fill the log.
                            onUnreadable = { ifCurrent { if (!_isUnreadable.getAndUpdate { true }) Diagnostics.problem(it, "footage") } },
                        ),
                    )
                }
            },
        )
    }

    init {
        viewModelScope.launch {
            observeFootage(cameraId).collect { footage ->
                timeline.value = footage
                val opened = playback.value
                if (opened != null && opened.id != beforeEvent) return@collect
                if (at == null) {
                    // Opens on the last moments recorded, which is most often what's being looked for.
                    footage.lastMoments()?.let { show(it, playing = false) }
                } else {
                    // From just before the event once the event itself is written, or else paused on the last picture
                    // before it, so as not to be carried into a recording that lasts no time. With neither, as just after
                    // Delete all, it waits for one that does. The writing comes a second at a time: played from just before
                    // the event while less than a second past that is written, at normal speed it would catch up and stop there.
                    if (footage.recordedAfter(at) != null) {
                        show(at - EVENT_LEAD, playing = true)
                    } else if (opened == null) {
                        footage.segments.lastOrNull { it.end > it.start }?.let {
                            show(it.end - 1.milliseconds, playing = false)
                            beforeEvent = playback.value?.id
                        }
                    }
                }
            }
        }
    }

    /** Where the last moments recorded start, or `null` while there's nothing there to show yet. */
    private fun FootageTimeline.lastMoments(): Instant? {
        val end = end ?: return null
        // Not from before the last stretch, when that has only just started: nothing may have been recorded then.
        val from = maxOf(stretches.last().start, end - OPENS_BEFORE_END)
        val segment = recordedAfter(from) ?: return null
        return maxOf(from, segment.start)
    }

    /** The first segment with a moment after [time] to show. */
    private fun FootageTimeline.recordedAfter(time: Instant): FootageSegment? =
        // A segment that lasts no time, until a second more of it is written or for good, covers no moment, not even its start.
        segments.firstOrNull { it.end > time && it.end > it.start }

    fun toggle() {
        if (state.value.playing) pause() else show(_position.value ?: return, playing = true)
    }

    fun pause() {
        show(_position.value ?: return, playing = false)
    }

    /** Goes to [time], and goes on playing if it was. */
    fun seek(time: Instant) = show(time, playback.value?.playing == true)

    /** Shows [time] while a finger is on the timeline; [seek] when it lifts picks playing back up. */
    fun scrub(time: Instant) = show(time, playing = false, keepPlaying = playback.value?.let { it.playing || resumes } == true)

    /** The finger lifted. */
    fun endScrub() {
        if (resumes) show(_position.value ?: return, playing = true)
    }

    fun skip(by: Duration) {
        seek((_position.value ?: return) + by)
    }

    /** Goes to just before the event after the moment on screen, or the one before it. */
    fun toEvent(next: Boolean) {
        val now = _position.value ?: return
        val events = state.value.events
        val event = (if (next) events.firstOrNull { it.isAhead(now) } else events.lastOrNull { it.isBehind(now) }) ?: return
        show(event.at - EVENT_LEAD, playing = true)
    }

    fun hasEvent(next: Boolean, position: Instant?): Boolean {
        val now = position ?: return false
        return state.value.events.any { if (next) it.isAhead(now) else it.isBehind(now) }
    }

    /** Whether "next" from [now] can land on this event. */
    private fun MotionEvent.isAhead(now: Instant) = at - EVENT_LEAD > now + 1.seconds

    /** Whether "previous" can: playing moves on from where the last jump landed, which mustn't be where it lands again. */
    private fun MotionEvent.isBehind(now: Instant) = at - EVENT_LEAD < now - PREVIOUS_SLACK

    /**
     * Whether playing at [position] has caught up with a recording that's still being made. It can go no faster than it's
     * made from there, whatever speed was chosen, until it's moved back. Finished footage just ends, at the speed chosen.
     */
    fun isCaughtUp(position: Instant?): Boolean {
        val now = position ?: return false
        // The one that began last: the one it follows can still be listed as ending as it begins, or just after.
        val last = state.value.timeline?.segments?.lastOrNull() ?: return false
        // The timeline hears of what's written a second at a time, and playing reads it as it's written: either may be ahead.
        return state.value.playing && last.isRecording && now >= last.end - CAUGHT_UP
    }

    fun cycleSpeed() {
        playback.update { it?.copy(from = _position.value ?: it.from, speed = SPEEDS[(SPEEDS.indexOf(it.speed) + 1) % SPEEDS.size]) }
    }

    /** Saves [length] from [from] as a video among the user's own. */
    fun save(length: Duration, from: Instant) {
        val camera = state.value.camera ?: return
        val footage = timeline.value ?: return
        if (!saving.compareAndSet(false, true)) return
        launchCatching {
            try {
                // Near the end of a stretch, the last of it: a clip as long as was asked for, wherever there's that much.
                val stretch = footage.stretches.firstOrNull { from in it }
                exportFootage(camera, footage, if (stretch == null) from else minOf(from, stretch.endInclusive - length).coerceAtLeast(stretch.start), length)
            } finally {
                saving.value = false
            }
        }
    }

    fun deleteAll() {
        val place = _position.value
        // Before they go, so that whatever is left, such as one still being recorded, opens as soon as it's known.
        playback.value = null
        _position.value = null
        _isUnreadable.value = false
        launchCatching(
            onFailure = {
                if (playback.value == null) place?.let(::seek) // Nothing went, so nothing has opened since.
                results.report(RecordingResult.NotDeleted)
            },
        ) { deleteFootage(cameraId) }
    }

    private var resumes = false

    private fun show(time: Instant, playing: Boolean, keepPlaying: Boolean = false) {
        val footage = timeline.value ?: return
        val start = footage.start ?: return
        val end = footage.end ?: return
        resumes = keepPlaying
        // Just inside the end, where there's still a picture to show.
        val within = time.coerceIn(start, maxOf(start, end - 1.milliseconds))
        _position.value = within
        playback.update { Playback(within, playing, it?.speed ?: 1, ++shown) }
    }

    @AssistedFactory
    @ManualViewModelAssistedFactoryKey
    @ContributesIntoMap(AppScope::class)
    interface Factory : ManualViewModelAssistedFactory {
        fun create(cameraId: CameraId, at: Instant?): RecordingsViewModel
    }

    internal companion object {
        val SPEEDS = listOf(1, 2, 4)
        val OPENS_BEFORE_END = 10.seconds

        /** How long before an event to start: what set it off has usually just happened. */
        val EVENT_LEAD = 3.seconds
        val PREVIOUS_SLACK = 5.seconds
        val CAUGHT_UP = 1.seconds
    }
}
