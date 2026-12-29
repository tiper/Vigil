package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraControls
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraSpeaker
import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import io.github.tiper.vigil.domain.model.LightLevel
import io.github.tiper.vigil.domain.model.SavedMedia
import io.github.tiper.vigil.domain.model.TalkLoudness
import io.github.tiper.vigil.domain.repository.CameraFeedRepository
import io.github.tiper.vigil.domain.repository.CameraControlsRepository
import io.github.tiper.vigil.domain.repository.CameraSpeakerRepository
import io.github.tiper.vigil.domain.repository.MediaRepository
import io.github.tiper.vigil.domain.repository.MotionEventRepository
import io.github.tiper.vigil.domain.repository.RecordingKeptException
import io.github.tiper.vigil.domain.repository.UnsavedRecordingRepository
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.time.TimeSource

/** What a viewer can change on the cameras that let Vigil: the light and lens of a phone being a camera. */
@Inject
class CameraControlsUseCase(private val repository: CameraControlsRepository) {
    suspend fun find(camera: Camera): CameraControls = repository.controls(camera)

    suspend fun light(camera: Camera, on: Boolean) = repository.setLight(camera, on)

    suspend fun lightLevel(camera: Camera, level: LightLevel) = repository.setLightLevel(camera, level)

    suspend fun lens(camera: Camera, lens: DeviceCameraLens) = repository.setLens(camera, lens)

    suspend fun mode(camera: Camera, mode: DeviceCameraMode) = repository.setMode(camera, mode)
}

/** Plays what the user says out of a camera. */
@Inject
class CameraSpeakerUseCase(private val repository: CameraSpeakerRepository) {
    suspend fun find(camera: Camera): CameraSpeaker? = repository.find(camera)

    suspend fun play(camera: Camera, speaker: CameraSpeaker, clip: ByteArray) = repository.play(camera, speaker, louder(clip, camera.talkLoudness))
}

/**
 * [clip], 16-bit little-endian, as loud as it goes: phones record speech far below what a camera's
 * small speaker needs. Measured past the odd click, which is clipped rather than left to set the
 * level; a clip that's only room noise isn't raised to a roar. [loudness] then sets where it ends up.
 */
internal fun louder(clip: ByteArray, loudness: TalkLoudness = TalkLoudness.Normal): ByteArray {
    val samples = ShortArray(clip.size / 2) { ((clip[it * 2].toInt() and 0xFF) or (clip[it * 2 + 1].toInt() shl 8)).toShort() }
    if (samples.isEmpty()) return clip
    val levels = IntArray(samples.size) { abs(samples[it].toInt()) }.apply { sort() }
    val level = levels[(levels.size - 1) * 995 / 1000]
    if (level < QUIETEST_SPEECH) return clip
    val gain = (LOUDEST.toFloat() / level).coerceIn(1f, MOST_GAIN) * loudness.gain
    return ByteArray(samples.size * 2).also { louder ->
        samples.forEachIndexed { index, sample ->
            val raised = (sample * gain).toInt().coerceIn(-LOUDEST, LOUDEST)
            louder[index * 2] = raised.toByte()
            louder[index * 2 + 1] = (raised shr 8).toByte()
        }
    }
}

private const val LOUDEST = 32_000
private const val QUIETEST_SPEECH = 100
private const val MOST_GAIN = 16f

@Inject
class TakeSnapshotUseCase(private val repository: MediaRepository) {
    suspend operator fun invoke(camera: Camera, jpeg: ByteArray): SavedMedia =
        repository.saveSnapshot(camera.name, jpeg, camera.orientation)
}

/**
 * Records a camera until the calling coroutine is cancelled or storage runs low, then finishes the
 * file, even though it was cancelled, and reports it through [RecordingResults]: whoever started
 * the recording may be gone by then. JPEG cameras give a Motion-JPEG movie; video cameras keep
 * their stream as encoded, with their sound.
 */
@Inject
class RecordCameraUseCase(
    private val repository: MediaRepository,
    private val feeds: CameraFeedRepository,
    private val results: RecordingResults,
) {
    val isSupported: Boolean get() = repository.isRecordingSupported

    suspend operator fun invoke(camera: Camera) {
        val recording = catching { repository.startRecording(camera.name, camera.orientation) }.getOrElse {
            results.report(RecordingResult.Failed)
            return
        }
        val start = TimeSource.Monotonic.markNow()
        var failed = false
        try {
            failed = catching {
                merge(feeds.encodedFrames(camera), feeds.audio(camera))
                    .takeWhile { item ->
                        val more = when (item) {
                            is CameraFeed.Frame -> recording.addFrame(item.jpeg, start.elapsedNow())
                            is CameraFeed.Video -> recording.addVideo(item.frame)
                            is AudioChunk -> recording.addSound(item)
                            else -> true
                        }
                        more && !recording.isFull
                    }
                    .collect()
            }.isFailure
        } finally {
            // Cancellation is the normal way to stop, so finish the file regardless.
            withContext(NonCancellable) {
                when {
                    recording.hasContent -> results.report(
                        try {
                            RecordingResult.Saved(recording.finish(keepUnsaved = true), storageFull = recording.isFull)
                        } catch (_: RecordingKeptException) {
                            RecordingResult.Kept
                        } catch (_: Exception) {
                            RecordingResult.Failed
                        },
                    )
                    else -> {
                        catching { recording.discard() }
                        if (failed) results.report(RecordingResult.Failed)
                    }
                }
            }
        }
    }
}

/** Tries again to save the recordings that couldn't be, and reports how it went through [RecordingResults]. */
@Inject
class RetryUnsavedRecordingsUseCase(
    private val unsaved: UnsavedRecordingRepository,
    private val events: MotionEventRepository,
    private val results: RecordingResults,
) {
    suspend operator fun invoke() {
        val retried = catching { unsaved.retry() }.getOrElse { return }
        // An event's video plays from its event: after a day of a full disk there could be hundreds to announce.
        val clips = catching { events.observeEvents().first().mapNotNullTo(HashSet()) { it.clip } }.getOrDefault(emptySet())
        retried.saved.filterNot { it.fileName in clips }.forEach { results.report(RecordingResult.Saved(it)) }
        if (retried.lost > 0) results.report(RecordingResult.Failed)
        if (retried.kept > 0) results.report(RecordingResult.Kept)
    }
}

/** How a recording ended, or that some couldn't be deleted. */
sealed interface RecordingResult {
    /**
     * @param storageFull it stopped by itself, to leave room to save it.
     * @param incomplete part of it couldn't be read, and was left out.
     */
    data class Saved(val media: SavedMedia, val storageFull: Boolean = false, val incomplete: Boolean = false) : RecordingResult

    /** It couldn't be saved, but can be tried again: see [RetryUnsavedRecordingsUseCase]. */
    data object Kept : RecordingResult
    data object Failed : RecordingResult

    /** Not all of a camera's footage could be deleted. */
    data object NotDeleted : RecordingResult
}

/** What became of recordings, for the app to tell about wherever the user has got to by then. */
@Inject
@SingleIn(AppScope::class)
class RecordingResults {
    private val channel = Channel<RecordingResult>(Channel.UNLIMITED)
    val results: Flow<RecordingResult> = channel.receiveAsFlow()

    fun report(result: RecordingResult) {
        channel.trySend(result)
    }
}
