package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.SavedMedia
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.domain.repository.CameraFeedRepository
import io.github.tiper.vigil.domain.repository.MediaRepository
import io.github.tiper.vigil.domain.repository.MotionEventRepository
import io.github.tiper.vigil.domain.repository.Recording
import io.github.tiper.vigil.domain.repository.RecordingKeptException
import io.github.tiper.vigil.domain.repository.UnsavedRecordingRepository
import io.github.tiper.vigil.domain.repository.UnsavedRecordingRepository.Retried
import io.github.tiper.vigil.domain.usecase.RecordCameraUseCase
import io.github.tiper.vigil.domain.usecase.RecordingResult
import io.github.tiper.vigil.domain.usecase.RecordingResults
import io.github.tiper.vigil.domain.usecase.RetryUnsavedRecordingsUseCase
import io.github.tiper.vigil.video.AudioFormat
import io.github.tiper.vigil.video.VideoFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(kotlin.time.ExperimentalTime::class)
class RecordCameraUseCaseTest {
    private val results = RecordingResults()
    private val recording = FakeRecording()
    private val camera = Camera(CameraId("a"), "Door", StreamSource.Rtsp("rtsp://camera/main"))
    private val saved = SavedMedia("a.mov", MediaLocation.Folder("Movies"))

    private fun record(feed: Flow<CameraFeed>, sound: Flow<AudioChunk> = emptyFlow()) =
        RecordCameraUseCase(FakeMedia(recording), FakeFeeds(feed, sound), results)

    private fun frames() = flow<CameraFeed> {
        repeat(3) { emit(CameraFeed.Frame(ByteArray(1))) }
        awaitCancellation()
    }

    @Test
    fun leavingTheScreenStillReportsTheRecording() = runTest {
        val job = launch { record(frames())(camera) }
        runCurrent()
        job.cancel()
        assertEquals(RecordingResult.Saved(saved), results.results.first())
    }

    @Test
    fun stopsByItselfWhenStorageRunsLow() = runTest {
        recording.fullAfter = 2
        record(frames())(camera)
        assertEquals(2, recording.frames)
        assertEquals(RecordingResult.Saved(saved, storageFull = true), results.results.first())
    }

    @Test
    fun stopsByItselfWhenTheMovieHoldsNoMore() = runTest {
        recording.holds = 2
        record(frames())(camera)
        assertEquals(2, recording.frames)
        assertEquals(RecordingResult.Saved(saved), results.results.first())
    }

    @Test
    fun stopsByItselfWhenTheMovieHoldsNoMoreSound() = runTest {
        recording.holdsSounds = 2
        val sound = flow {
            delay(1) // After the pictures, which then stop coming.
            repeat(3) { emit(AudioChunk(AudioFormat.Opus(2), ByteArray(1))) }
            awaitCancellation()
        }
        val job = launch { record(frames(), sound)(camera) }
        advanceTimeBy(1.seconds)
        assertTrue(job.isCompleted)
        assertEquals(2, recording.sounds)
        assertEquals(RecordingResult.Saved(saved), results.results.first())
    }

    @Test
    fun aFileThatCannotBeSavedIsReportedAsFailed() = runTest {
        recording.saves = false
        val job = launch { record(frames())(camera) }
        runCurrent()
        job.cancel()
        assertEquals(RecordingResult.Failed, results.results.first())
    }

    @Test
    fun aRecordingKeptToTryAgainIsReportedAsKept() = runTest {
        recording.saves = false
        recording.keeps = true
        record(flow { emit(CameraFeed.Frame(ByteArray(1))) })(camera)
        assertEquals(RecordingResult.Kept, results.results.first())
    }

    @Test
    fun tryingAgainSaysHowEachWent() = runTest {
        assertEquals(emptyList(), retry(Retried()))
        assertEquals(listOf(RecordingResult.Saved(saved), RecordingResult.Kept), retry(Retried(listOf(saved), kept = 2)))
        assertEquals(listOf<RecordingResult>(RecordingResult.Failed), retry(Retried(lost = 1)))
    }

    @Test
    fun eventVideosSavedByTryingAgainSayNothing() = runTest {
        val clips = List(30) { SavedMedia("clip $it.mov", MediaLocation.Folder("Movies")) }
        assertEquals(listOf<RecordingResult>(RecordingResult.Saved(saved)), retry(Retried(clips + saved), clips.map { it.fileName }))
    }

    /** What trying again says, with events whose videos are [clips]. */
    private suspend fun retry(retried: Retried, clips: List<String> = emptyList()): List<RecordingResult> {
        val unsaved = object : UnsavedRecordingRepository {
            override fun observeSize(): Flow<Long> = emptyFlow()
            override suspend fun freeSpace() = Long.MAX_VALUE
            override suspend fun retry() = retried
            override suspend fun deleteAll() = Unit
        }
        val events = clips.map { MotionEvent(it, CameraId("a"), "Front", Instant.fromEpochSeconds(0), jpeg = null, clip = it) }
        RetryUnsavedRecordingsUseCase(unsaved, EventLog(events), results)()
        results.report(RecordingResult.Saved(saved, storageFull = true)) // The end.
        return results.results.takeWhile { it != RecordingResult.Saved(saved, storageFull = true) }.toList()
    }

    private class EventLog(events: List<MotionEvent>) : MotionEventRepository {
        private val events = MutableStateFlow(events)
        override fun observeEvents(): Flow<List<MotionEvent>> = events
        override fun observeUnseenCount(): Flow<Int> = emptyFlow()
        override suspend fun picture(id: String): ByteArray? = null
        override suspend fun add(event: MotionEvent) = Unit
        override suspend fun attachClip(id: String, fileName: String) = false
        override suspend fun remove(id: String): MotionEvent? = null
        override suspend fun remove(ids: Set<String>): List<MotionEvent> = emptyList()
        override suspend fun restore(events: List<MotionEvent>) = Unit
        override suspend fun markSeen() = Unit
    }

    @Test
    fun resultsWaitHoweverManyThereAre() = runTest {
        repeat(1_000) { results.report(RecordingResult.Saved(saved)) }
        results.report(RecordingResult.Kept)
        assertEquals(RecordingResult.Kept, withTimeoutOrNull(1.seconds) { results.results.first { it is RecordingResult.Kept } })
    }

    @Test
    fun aFeedFailingBeforeAnyPictureSavesNothing() = runTest {
        record(flow { error("gone") })(camera)
        assertTrue(recording.discarded)
        assertEquals(RecordingResult.Failed, results.results.first())
    }

    @Test
    fun aFailureIsReportedEvenIfWhatIsLeftCannotBeDeleted() = runTest {
        recording.discards = false
        record(flow { error("gone") })(camera)
        assertEquals(RecordingResult.Failed, results.results.first())
    }

    @Test
    fun aFeedFailingLaterKeepsWhatWasRecorded() = runTest {
        record(flow { emit(CameraFeed.Frame(ByteArray(1))); delay(1); error("gone") })(camera)
        assertFalse(recording.discarded)
        assertEquals(RecordingResult.Saved(saved), results.results.first())
    }

    private inner class FakeRecording : Recording {
        var frames = 0
        var fullAfter = Int.MAX_VALUE
        var holds = Int.MAX_VALUE
        var sounds = 0
        var holdsSounds = Int.MAX_VALUE
        var saves = true
        var keeps = false
        var discards = true
        var discarded = false
        override val hasContent get() = frames > 0
        override val isFull get() = frames >= fullAfter
        override suspend fun addFrame(jpeg: ByteArray, timestamp: Duration) = (frames < holds).also { if (it) frames++ }
        override suspend fun addVideo(frame: VideoFrame) = true
        override suspend fun addSound(chunk: AudioChunk) = (sounds < holdsSounds).also { if (it) sounds++ }
        override suspend fun finish(keepUnsaved: Boolean) = when {
            saves -> saved
            keeps && keepUnsaved -> throw RecordingKeptException(saved.fileName, IllegalStateException("no room"))
            else -> error("no room")
        }
        override suspend fun discard() { if (discards) discarded = true else error("in use") }
    }

    private class FakeMedia(private val recording: Recording) : MediaRepository {
        override val isRecordingSupported = true
        override suspend fun saveSnapshot(cameraName: String, jpeg: ByteArray, orientation: PictureOrientation) = error("unused")
        override suspend fun startRecording(cameraName: String, orientation: PictureOrientation, at: kotlin.time.Instant?) = recording
        override suspend fun playVideo(fileName: String) = false
        override suspend fun deleteVideo(fileName: String) = Unit
    }

    private class FakeFeeds(private val feed: Flow<CameraFeed>, private val sound: Flow<AudioChunk>) : CameraFeedRepository {
        override fun frames(camera: Camera): Flow<CameraFeed> = emptyFlow()
        override fun encodedFrames(camera: Camera) = feed
        override fun retry(camera: Camera) = Unit
        override fun stats(camera: Camera): Flow<StreamStats?> = emptyFlow()
        override fun audio(camera: Camera) = sound
    }
}
