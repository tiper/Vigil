package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.data.StorageLocation
import io.github.tiper.vigil.data.repository.DefaultMediaRepository
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.domain.model.PictureOrientation
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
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

    private suspend fun recording() = DefaultMediaRepository(library, UnsavedRecordings(StorageLocation(folder.path), library, Dispatchers.Unconfined), Dispatchers.Unconfined).startRecording("Door", PictureOrientation())
        .also { it.addFrame(ByteArray(10), Duration.ZERO) }

    @Test
    fun discardingClosesTheScratchFile() = runTest {
        recording().discard()
        library.assertScratchGone()
    }

    @Test
    fun aScratchFileThatCannotBeFlushedIsClosed() = runTest {
        library.scratchFull = true
        val recording = recording()
        assertEquals(NO_SPACE, assertFailsWith<IOException> { recording.finish() }.message)
        library.assertScratchGone()
    }

    @Test
    fun aMovieThatCannotBeCreatedLeavesNoScratchFile() = runTest {
        val recording = recording()
        assertEquals(NOT_CREATED, assertFailsWith<IOException> { recording.finish() }.message)
        library.assertScratchGone()
    }

    @Test
    fun aSavedMovieIsSavedEvenIfItsScratchFileCannotBeDeleted() = runTest {
        library.savesTo = MediaLocation.Folder(folder.path)
        library.scratchStuck = true
        assertEquals(library.savesTo, recording().finish().location)
        assertEquals(library.savesTo, recording().finish(keepUnsaved = true).location)
    }

    @Test
    fun aPartialMovieThatCannotBeDeletedStillSaysWhatWentWrong() {
        val movie = folder.resolve("Door.mov")
        assertFailsWith<OutOfMemoryError> {
            writeFile(Path(folder.path), movie.name) {
                // A folder with something in it can't be deleted.
                movie.delete()
                movie.resolve("something").mkdirs()
                throw OutOfMemoryError()
            }
        }
    }

    @Test
    fun aMovieThatCannotBeOpenedIsLeftAsItWas() {
        val movie = folder.resolve("Door.mov").apply { writeText("saved before") }
        movie.setWritable(false)
        assertFailsWith<IOException> { writeFile(Path(folder.path), movie.name) {} }
        assertEquals("saved before", movie.readText())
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
        val roomy = recording()
        assertFalse(roomy.isFull)
        roomy.discard()

        library.scratchSpace = 1_000_000
        val cramped = recording()
        assertTrue(cramped.isFull)
        cramped.discard()
    }

    private inner class Library : MediaLibrary {
        var scratchFull = false
        var scratchStuck = false
        var savesTo: MediaLocation? = null
        var scratchSpace = Long.MAX_VALUE
        private lateinit var file: RawSink

        /** Closed as well as deleted: writing to a file that's only deleted still works. */
        fun assertScratchGone() {
            assertContentEquals(emptyArray(), folder.resolve("unsaved").list())
            assertFailsWith<IllegalStateException> { file.write(Buffer().apply { writeByte(0) }, 1) }
        }

        override val supportsRecording = true
        override suspend fun savePicture(fileName: String, jpeg: ByteArray): MediaLocation = error("unused")
        override suspend fun saveVideo(fileName: String, mimeType: String, write: (RawSink) -> Unit): MediaLocation = savesTo ?: throw IOException(NOT_CREATED)
        override fun playVideo(fileName: String) = false
        override fun deleteVideo(fileName: String) = Unit
        override fun findVideo(fileName: String, bytes: Long) = null
        override fun freeSpace() = Long.MAX_VALUE
        override fun freeSpace(directory: String) = scratchSpace

        override fun createScratch(path: Path): Scratch {
            val scratch = FileScratch(path)
            return object : Scratch by scratch {
                override fun sink(): RawSink {
                    file = scratch.sink()
                    return if (scratchFull) FullSink(file) else file
                }

                override fun delete() {
                    scratch.delete()
                    if (scratchStuck) throw IOException("In use by another program")
                }
            }
        }
    }

    private class FullSink(sink: RawSink) : RawSink by sink {
        override fun write(source: Buffer, byteCount: Long) = throw IOException(NO_SPACE)
    }

    private companion object {
        const val NO_SPACE = "No space left on device"
        const val NOT_CREATED = "Can't create the movie"
    }
}
