package io.github.tiper.vigil.data.footage

import io.github.tiper.vigil.data.StorageLocation
import io.github.tiper.vigil.data.media.MediaLibrary
import io.github.tiper.vigil.data.repository.DefaultFootageRepository
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageItem
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.video.VideoFrame
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.RawSink
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory

/** Following a segment as it's recorded, through iOS's own files, which stay at their end once read to it. */
@OptIn(ExperimentalTime::class, ExperimentalForeignApi::class)
class FollowedFootageTest {
    private val root = Path(NSTemporaryDirectory(), "vigil-footage-${Random.nextLong().toULong()}")
    private val camera = CameraId("front/door")
    private val start = Instant.fromEpochMilliseconds(1_800_000_000_000)

    private fun frame(at: Int) = FootageItem.Video(at.milliseconds, VideoFrame(listOf(ByteArray(100)), at * 90L, isKeyframe = at % 2_000 == 0))

    @AfterTest
    fun cleanUp() {
        NSFileManager.defaultManager.removeItemAtPath(root.toString(), null)
    }

    @Test
    fun aFollowedSegmentGoesOnAsItIsWrittenAndEndsOnceItIsFinished() = runTest {
        SystemFileSystem.createDirectories(root)
        val footage = DefaultFootageRepository(StorageLocation(root.toString()), Library, Dispatchers.Unconfined)
        val writer = footage.record(camera, start)
        writer.add(frame(0))
        val segment = footage.observeSegments().first().single()
        val read = mutableListOf<Int>()
        val reading = launch { footage.read(segment, follow = true).collect { read += it.at.inWholeMilliseconds.toInt() } }
        runCurrent()
        assertEquals(listOf(0), read)
        assertTrue(reading.isActive, "waits for more")

        // Flushed once a second has gone by, twice: 2 500 isn't on disk until it's finished.
        listOf(500, 1_000, 1_500, 2_000, 2_500).forEach { writer.add(frame(it)) }
        runCurrent()
        assertEquals(listOf(0, 500, 1_000, 1_500, 2_000), read)
        assertTrue(reading.isActive)

        writer.close()
        runCurrent()
        assertEquals(listOf(0, 500, 1_000, 1_500, 2_000, 2_500), read)
        assertTrue(reading.isCompleted, "ends with the segment")
    }

    private object Library : MediaLibrary {
        override val supportsRecording = true
        override suspend fun savePicture(fileName: String, jpeg: ByteArray): MediaLocation = error("unused")
        override suspend fun saveVideo(fileName: String, mimeType: String, write: (RawSink) -> Unit): MediaLocation = error("unused")
        override fun playVideo(fileName: String) = false
        override fun deleteVideo(fileName: String) = Unit
        override fun findVideo(fileName: String, bytes: Long) = null
        override fun freeSpace() = Long.MAX_VALUE
    }
}
