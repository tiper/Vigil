package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import io.github.tiper.vigil.domain.model.BackgroundRecording
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageItem
import io.github.tiper.vigil.domain.model.FootageRetention
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.model.FootageTimeline
import io.github.tiper.vigil.domain.model.RecordingMode
import io.github.tiper.vigil.domain.model.expired
import io.github.tiper.vigil.domain.repository.FootageRepository
import io.github.tiper.vigil.domain.repository.MediaRepository
import io.github.tiper.vigil.domain.repository.Recording
import io.github.tiper.vigil.domain.repository.SettingsRepository
import io.github.tiper.vigil.domain.repository.UnsavedRecordingRepository
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withContext

/** Whether this device can record cameras by itself, and when. */
@Inject
class RecordingSupportUseCase(private val footage: FootageRepository) {
    val isSupported: Boolean get() = footage.isSupported
    val background: BackgroundRecording get() = footage.background
}

@Inject
class ObserveRecordingModeUseCase(private val settings: SettingsRepository) {
    operator fun invoke(camera: CameraId): Flow<RecordingMode> =
        settings.observeViewSettings().map { it.recording[camera] ?: RecordingMode.Off }.distinctUntilChanged()
}

@Inject
class SetRecordingModeUseCase(private val settings: SettingsRepository) {
    suspend operator fun invoke(camera: CameraId, mode: RecordingMode) = settings.updateViewSettings {
        it.copy(recording = if (mode == RecordingMode.Off) it.recording - camera else it.recording + (camera to mode))
    }
}

@Inject
class SetFootageRetentionUseCase(private val settings: SettingsRepository) {
    suspend operator fun invoke(retention: FootageRetention) = settings.updateViewSettings { it.copy(retention = retention) }
}

/** Whether keeping footage within new limits would delete any that the ones in use keep. */
@OptIn(ExperimentalTime::class)
@Inject
class RetentionDeletesUseCase(private val footage: FootageRepository, private val settings: SettingsRepository) {
    suspend operator fun invoke(retention: FootageRetention): Boolean {
        val now = Clock.System.now()
        val segments = footage.observeSegments().first()
        return retention.expired(segments, now).size > settings.observeViewSettings().first().retention.expired(segments, now).size
    }
}

/** One camera's footage, as it grows and as the oldest goes. It ends with an unreadable timeline when it, or some of it, can't be looked up; observing it again tries again. */
@Inject
class ObserveFootageUseCase(private val footage: FootageRepository) {
    operator fun invoke(camera: CameraId): Flow<FootageTimeline> =
        flow {
            footage.lookAgain(camera)
            emitAll(footage.observeSegments())
        }.map { all -> all.filter { it.cameraId == camera } }.distinctUntilChanged().map { FootageTimeline(it) }
            .catch {
                Diagnostics.problem(it, "footage")
                emit(FootageTimeline(emptyList(), isUnreadable = true))
            }
}

/** How many bytes all footage takes, with the recordings that couldn't be saved. Ends without saying when footage can't be looked up. */
@Inject
class ObserveFootageSizeUseCase(private val footage: FootageRepository, private val unsaved: UnsavedRecordingRepository) {
    operator fun invoke(): Flow<Long> =
        combine(footage.observeSegments(), unsaved.observeSize()) { all, kept -> all.sumOf { it.bytes } + kept }.distinctUntilChanged()
            .catch { Diagnostics.problem(it, "footage") }
}

@Inject
class ReadFootageUseCase(private val footage: FootageRepository) {
    operator fun invoke(segment: FootageSegment, from: Duration = Duration.ZERO, follow: Boolean = false): Flow<FootageItem> =
        footage.read(segment, from, follow)
}

/**
 * Deletes one camera's footage, or everyone's along with the recordings that couldn't be saved. Fails, keeping every
 * reason, if any can't be looked up or deleted, once the rest is deleted.
 */
@Inject
class DeleteFootageUseCase(private val footage: FootageRepository, private val unsaved: UnsavedRecordingRepository) {
    suspend operator fun invoke(camera: CameraId) = footage.deleteAll(camera)

    suspend fun all() {
        val listed = catching { footage.lookAgain() }
        val deleted = catching { footage.delete(footage.observeSegments().first()) }
        val failures = listOf(catching { unsaved.deleteAll() }, deleted, listed).mapNotNull { it.exceptionOrNull() }
        failures.firstOrNull()?.let { failed ->
            failures.drop(1).forEach(failed::addSuppressed)
            throw failed
        }
    }
}

/**
 * Saves a stretch of footage as a movie among the user's videos, where other apps can play and
 * share it, and reports it through [RecordingResults]. A segment that fails to read is left
 * out from there on, and the result says so. Cancelling leaves nothing behind.
 */
@OptIn(ExperimentalTime::class)
@Inject
class ExportFootageUseCase(
    private val footage: FootageRepository,
    private val media: MediaRepository,
    private val results: RecordingResults,
) {
    suspend operator fun invoke(camera: Camera, timeline: FootageTimeline, from: Instant, length: Duration) {
        val until = from + length
        var recording: Recording? = null
        var saved = false
        var incomplete = false
        try {
            val result = catching {
                var first = from
                var video: Boolean? = null
                var more = true
                for (segment in timeline.segments) {
                    if (segment.end <= from) continue
                    if (segment.start >= until || !more) break
                    footage.read(segment, (from - segment.start).coerceAtLeast(Duration.ZERO))
                        .catch {
                            Diagnostics.problem(it, "footage")
                            incomplete = true
                        }
                        .takeWhile { item ->
                            val time = segment.start + item.at
                            if (time >= until) return@takeWhile false.also { more = false }
                            val open = recording ?: media.startRecording(camera.name, camera.orientation, time).also {
                                recording = it
                                first = time
                            }
                            // A movie is of one kind: a camera that changed from pictures to video ends it.
                            more = when (item) {
                                is FootageItem.Picture -> video != true && open.addFrame(item.jpeg, time - first)
                                is FootageItem.Video -> video != false && open.addVideo(item.frame)
                                is FootageItem.Sound -> open.addSound(item.chunk)
                            } && !open.isFull
                            if (item !is FootageItem.Sound) video = item is FootageItem.Video
                            more
                        }
                        .collect()
                }
                val open = recording?.takeIf { it.hasContent } ?: return@catching RecordingResult.Failed
                RecordingResult.Saved(open.finish(), storageFull = open.isFull, incomplete = incomplete).also { saved = true }
            }
            results.report(result.getOrDefault(RecordingResult.Failed))
        } finally {
            if (!saved) withContext(NonCancellable) { catching { recording?.discard() } }
        }
    }
}
