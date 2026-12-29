package io.github.tiper.vigil.domain.footage

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.BackgroundRecording
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageItem
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.model.FootageTimeline
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.SavedMedia
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.repository.FootageRepository
import io.github.tiper.vigil.domain.repository.MediaRepository
import io.github.tiper.vigil.domain.repository.Recording
import io.github.tiper.vigil.domain.usecase.ExportFootageUseCase
import io.github.tiper.vigil.domain.usecase.RecordingResult
import io.github.tiper.vigil.domain.usecase.RecordingResults
import io.github.tiper.vigil.video.VideoFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalTime::class)
class ExportFootageUseCaseTest {
    private val camera = Camera(CameraId("a"), "Door", StreamSource.Mjpeg("http://192.0.2.5/video"))
    private val epoch = Instant.fromEpochSeconds(1_800_000_000)
    private val segments = List(3) { FootageSegment(camera.id, epoch + (it * 10).seconds, 10.seconds, 1) }
    private val saved = SavedMedia("a.mov", MediaLocation.Folder("Movies"))

    /** When each picture of the clip is from, since the clip's start. */
    private val pictures = mutableListOf<Duration>()

    /** How saving all of [segments] ends, when [unreadable] can't be read, or only their picture can if they [failLater]. */
    private suspend fun export(vararg unreadable: FootageSegment, failLater: Boolean = false, canWrite: Boolean = true): RecordingResult {
        val results = RecordingResults()
        ExportFootageUseCase(Footage(unreadable.toSet(), failLater), Media(canWrite), results)(camera, FootageTimeline(segments), epoch, 30.seconds)
        return results.results.first()
    }

    @Test
    fun aClipOfWhatCanAllBeReadIsWhole() = runTest {
        assertEquals(RecordingResult.Saved(saved), export())
        assertEquals(listOf(0.seconds, 10.seconds, 20.seconds), pictures)
    }

    @Test
    fun aSegmentThatCannotBeReadIsLeftOutOfTheClipWhichSaysSo() = runTest {
        assertEquals(RecordingResult.Saved(saved, incomplete = true), export(segments[1]))
        assertEquals(listOf(0.seconds, 20.seconds), pictures)
    }

    @Test
    fun aSegmentThatFailsPartwayIsInTheClipUpToThereWhichSaysSo() = runTest {
        assertEquals(RecordingResult.Saved(saved, incomplete = true), export(segments[1], failLater = true))
        assertEquals(listOf(0.seconds, 10.seconds, 20.seconds), pictures)
    }

    @Test
    fun aClipOfNothingThatCanBeReadFails() = runTest {
        assertEquals(RecordingResult.Failed, export(*segments.toTypedArray()))
    }

    @Test
    fun aClipThatCannotBeWrittenFails() = runTest {
        assertEquals(RecordingResult.Failed, export(canWrite = false))
    }

    /** One picture at the start of each segment. */
    private class Footage(private val unreadable: Set<FootageSegment>, private val failLater: Boolean) : FootageRepository {
        override val isSupported = true
        override val background = BackgroundRecording.WhileRunning
        override fun observeSegments() = error("Not used")
        override suspend fun record(cameraId: CameraId, start: Instant) = error("Not used")
        override fun read(segment: FootageSegment, from: Duration, follow: Boolean): Flow<FootageItem> = flow {
            if (segment !in unreadable || failLater) emit(FootageItem.Picture(Duration.ZERO, ByteArray(1)))
            check(segment !in unreadable) { "Can't read it" }
        }

        override suspend fun delete(segments: List<FootageSegment>) = error("Not used")
        override suspend fun deleteAll(cameraId: CameraId) = error("Not used")
        override suspend fun freeSpace() = error("Not used")
    }

    private inner class Media(private val canWrite: Boolean) : MediaRepository {
        override val isRecordingSupported = true
        override suspend fun saveSnapshot(cameraName: String, jpeg: ByteArray, orientation: PictureOrientation) = error("Not used")
        override suspend fun playVideo(fileName: String) = error("Not used")
        override suspend fun deleteVideo(fileName: String) = error("Not used")
        override suspend fun startRecording(cameraName: String, orientation: PictureOrientation, at: Instant?) = object : Recording {
            override val hasContent get() = pictures.isNotEmpty()
            override val isFull = false
            override suspend fun addFrame(jpeg: ByteArray, timestamp: Duration): Boolean {
                check(canWrite || pictures.isEmpty()) { "Disk full" }
                return pictures.add(timestamp)
            }

            override suspend fun addVideo(frame: VideoFrame) = error("Not used")
            override suspend fun addSound(chunk: AudioChunk) = error("Not used")
            override suspend fun finish(keepUnsaved: Boolean) = saved
            override suspend fun discard() = Unit
        }
    }
}
