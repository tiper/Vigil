package io.github.tiper.vigil.testing

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.BackgroundRecording
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageItem
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.SavedMedia
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.domain.repository.CameraFeedRepository
import io.github.tiper.vigil.domain.repository.FootageRepository
import io.github.tiper.vigil.domain.repository.FootageWriter
import io.github.tiper.vigil.domain.repository.MediaRepository
import io.github.tiper.vigil.domain.repository.Recording
import io.github.tiper.vigil.domain.repository.UnsavedRecordingRepository
import io.github.tiper.vigil.video.VideoFrame
import kotlin.time.Duration
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.yield

/** Each camera's video keeps coming until whoever watches it stops, unless [ending]. */
class FakeFeeds(var ending: Boolean = false, var feed: Flow<CameraFeed> = emptyFlow()) : CameraFeedRepository {
    override fun frames(camera: Camera): Flow<CameraFeed> = feed
    override fun encodedFrames(camera: Camera): Flow<CameraFeed> = flow { if (!ending) awaitCancellation() }
    override fun retry(camera: Camera) = Unit
    override fun stats(camera: Camera): Flow<StreamStats?> = emptyFlow()
    override fun audio(camera: Camera): Flow<AudioChunk> = emptyFlow()
}

/** Recordings that keep nothing, counting how many were [started] and [finished], and the videos [deleted]. */
@OptIn(ExperimentalTime::class)
class FakeMedia : MediaRepository {
    var started = 0
    var finished = 0
    val deleted = mutableListOf<String>()

    override val isRecordingSupported = true
    override suspend fun saveSnapshot(cameraName: String, jpeg: ByteArray, orientation: PictureOrientation): SavedMedia = error("Not used")
    override suspend fun playVideo(fileName: String) = fileName !in deleted

    override suspend fun deleteVideo(fileName: String) {
        deleted += fileName
    }

    override suspend fun startRecording(cameraName: String, orientation: PictureOrientation, at: Instant?): Recording {
        started++
        return object : Recording {
            override suspend fun addFrame(jpeg: ByteArray, timestamp: Duration) = true
            override suspend fun addVideo(frame: VideoFrame) = true
            override suspend fun addSound(chunk: AudioChunk) = true
            override val hasContent = false
            override val isFull = false
            override suspend fun finish(keepUnsaved: Boolean) = SavedMedia("clip.mp4", MediaLocation.Folder("Movies"))
            override suspend fun discard() {
                finished++
            }
        }
    }
}

/**
 * Footage this device recorded by itself: [segments], each read as nothing. [deleteAll] keeps those still recording, as the
 * real one does. Deleting throws while [failing], looking it up or again while [unreadable], and looking again for the footage of one of
 * [unreadableCameras]; so does deleting all of a camera's, once the rest is deleted.
 */
@OptIn(ExperimentalTime::class)
class FakeFootage(
    override val isSupported: Boolean = true,
    override val background: BackgroundRecording = BackgroundRecording.WhileRunning,
) : FootageRepository {
    val segments = MutableStateFlow<List<FootageSegment>>(emptyList())
    var failing = false
    var unreadable = false
    val unreadableCameras = mutableSetOf<CameraId>()

    override fun observeSegments(): Flow<List<FootageSegment>> = segments.onStart { if (unreadable) error("Can't list the folder") }
    override suspend fun lookAgain(cameraId: CameraId?) {
        check(!unreadable) { "Can't list the folder" }
        check(if (cameraId == null) unreadableCameras.isEmpty() else cameraId !in unreadableCameras) { "Can't list the camera's folder" }
    }
    override suspend fun record(cameraId: CameraId, start: Instant): FootageWriter = error("Not used")
    /** What each [read] gives. */
    var items: Flow<FootageItem> = emptyFlow()

    /** Where each [read] started, into its segment. */
    val reads = mutableListOf<Duration>()

    /** Whether each [read] asked to follow a segment as it's written. */
    val follows = mutableListOf<Boolean>()

    override fun read(segment: FootageSegment, from: Duration, follow: Boolean): Flow<FootageItem> {
        reads += from
        follows += follow
        return items
    }

    override suspend fun delete(segments: List<FootageSegment>) {
        if (failing) error("Disk full")
        this.segments.update { it - segments.toSet() }
    }

    override suspend fun deleteAll(cameraId: CameraId) {
        if (failing) error("Disk full")
        segments.update { list -> list.filterNot { it.cameraId == cameraId && !it.isRecording } }
        yield() // As the real one is still busy when what's left is known.
        lookAgain(cameraId)
    }

    override suspend fun freeSpace() = 0L
}

/** Recordings that couldn't be saved, [bytes] of them, until they're deleted. */
class FakeUnsavedRecordings(bytes: Long = 0) : UnsavedRecordingRepository {
    val bytes = MutableStateFlow(bytes)
    override fun observeSize(): Flow<Long> = bytes
    override suspend fun freeSpace() = Long.MAX_VALUE
    override suspend fun retry() = UnsavedRecordingRepository.Retried()
    override suspend fun deleteAll() {
        bytes.value = 0
    }
}
