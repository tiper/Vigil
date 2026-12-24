package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.data.repository.DefaultMediaRepository
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.domain.model.PictureOrientation
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.RawSink
import kotlinx.io.files.Path

/** What a recording that isn't saved leaves on the disk. */
class FailedSaveTest {
    private val folder = createTempDirectory("vigil").toFile()
    private val library = Library()

    @AfterTest
    fun cleanUp() {
        folder.deleteRecursively()
    }

    private suspend fun recording() = DefaultMediaRepository(library, Dispatchers.Unconfined).startRecording("Door", PictureOrientation())
        .also { it.addFrame(ByteArray(10), Duration.ZERO) }

    @Test
    fun discardingClosesTheScratchFile() = runTest {
        recording().discard()
        library.assertScratchClosed()
    }

    @Test
    fun aScratchFileThatCannotBeFlushedIsClosed() = runTest {
        library.scratchFull = true
        val recording = recording()
        assertFailsWith<IOException> { recording.finish() }
        library.assertScratchClosed()
    }

    @Test
    fun runningOutOfMemoryLeavesNoPartialMovie() {
        assertFailsWith<OutOfMemoryError> {
            writeFile(Path(folder.path), "Door.mov") { throw OutOfMemoryError() }
        }
        assertContentEquals(emptyArray(), folder.list())
    }

    @Test
    fun stopsWhenTheScratchFilesDiskIsAlmostFull() = runTest {
        assertFalse(recording().isFull)
        library.scratchSpace = 1_000_000
        assertTrue(recording().isFull)
    }

    private inner class Library : MediaLibrary {
        var scratchFull = false
        var scratchSpace = Long.MAX_VALUE
        private lateinit var file: RawSink

        /** Writing to a file that's only deleted still works. */
        fun assertScratchClosed() {
            assertFailsWith<IllegalStateException> { file.write(Buffer().apply { writeByte(0) }, 1) }
        }

        override val supportsRecording = true
        override suspend fun savePicture(fileName: String, jpeg: ByteArray): MediaLocation = error("unused")
        override suspend fun saveVideo(fileName: String, mimeType: String, write: (RawSink) -> Unit): MediaLocation = error("unused")
        override fun playVideo(fileName: String) = false
        override fun deleteVideo(fileName: String) = Unit
        override fun freeSpace() = Long.MAX_VALUE
        override fun scratchSpace() = scratchSpace

        override fun createScratch(): Scratch {
            val scratch = FileScratch(Path(folder.path, "scratch.tmp"))
            return object : Scratch by scratch {
                override fun sink(): RawSink {
                    file = scratch.sink()
                    return if (scratchFull) FullSink(file) else file
                }
            }
        }
    }

    private class FullSink(sink: RawSink) : RawSink by sink {
        override fun write(source: Buffer, byteCount: Long) = throw IOException("No space left on device")
    }
}
