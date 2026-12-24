package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.data.StorageLocation
import io.github.tiper.vigil.data.repository.DefaultMediaRepository
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.repository.Recording
import io.github.tiper.vigil.domain.repository.RecordingKeptException
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.RawSink
import kotlinx.io.asSink
import kotlinx.io.readByteArray

@OptIn(ExperimentalTime::class)
class UnsavedRecordingsTest {
    private val folder = createTempDirectory("vigil").toFile()
    private val unsavedFolder = folder.resolve("unsaved")
    private val videos = folder.resolve("videos").apply { mkdir() }
    private val library = Library()

    @AfterTest
    fun cleanUp() {
        folder.deleteRecursively()
    }

    /** What Vigil has each time it starts. */
    private fun start() = UnsavedRecordings(StorageLocation(folder.path), library, Dispatchers.Unconfined)

    private suspend fun UnsavedRecordings.record(): Recording = DefaultMediaRepository(library, this, Dispatchers.Unconfined)
        .startRecording("Door", PictureOrientation())
        .also { recording -> repeat(3) { recording.addFrame(ByteArray(100) { _ -> it.toByte() }, (it * 40).milliseconds) } }

    private suspend fun UnsavedRecordings.keep() {
        library.isFull = true
        assertFailsWith<RecordingKeptException> { record().finish(keepUnsaved = true) }
        library.isFull = false
    }

    /** The movie the frames of [record] make. */
    private val movie: ByteArray = Buffer().also { out ->
        val samples = Buffer()
        val writer = MjpegMovWriter(samples, PictureOrientation())
        repeat(3) { writer.addFrame(ByteArray(100) { _ -> it.toByte() }, (it * 40).milliseconds) }
        writer.finish(out)
        samples.transferTo(out)
    }.readByteArray()

    private fun assertSaved() {
        assertContentEquals(movie, videos.listFiles()!!.single().readBytes())
        assertContentEquals(emptyArray(), unsavedFolder.list())
    }

    /** Makes everything kept as old as if recorded [days] ago. */
    private fun age(days: Int) {
        val then = (Clock.System.now() - days.days).toEpochMilliseconds()
        unsavedFolder.listFiles()!!.forEach { it.renameTo(File(unsavedFolder, "$then-${it.name.substringAfter('-')}")) }
    }

    @Test
    fun aRecordingSavedAtOnceLeavesNothingBehind() = runTest {
        start().record().finish(keepUnsaved = true)
        assertSaved()
    }

    @Test
    fun aRecordingThatCannotBeSavedCanBeTriedAgain() = runTest {
        val unsaved = start()
        unsaved.keep()
        assertEquals(emptyList(), videos.list()!!.toList())
        val retried = unsaved.retry()
        assertEquals(videos.list()!!.toList(), retried.saved.map { it.fileName })
        assertEquals(0, retried.kept)
        assertSaved()
    }

    @Test
    fun aRecordingIsStillThereTheNextTimeVigilStarts() = runTest {
        start().keep()
        assertEquals(1, start().retry().saved.size)
        assertSaved()
    }

    @Test
    fun oneThatStillCannotBeSavedStays() = runTest {
        start().keep()
        library.isFull = true
        assertEquals(1, start().retry().kept)
        library.isFull = false
        library.free = 1_000_000
        assertEquals(1, start().retry().kept, "tried without room for it")
        library.free = Long.MAX_VALUE
        assertEquals(1, start().retry().saved.size)
    }

    @Test
    fun aWeekOldRecordingIsTriedOnceMoreThenDeleted() = runTest {
        start().keep()
        age(days = 6)
        library.isFull = true
        assertEquals(1, start().retry().kept)
        age(days = 8)
        val retried = start().retry()
        assertEquals(0 to 1, retried.kept to retried.lost)
        assertContentEquals(emptyArray(), unsavedFolder.list())

        start().keep()
        age(days = 8)
        assertEquals(1, start().retry().saved.size)
    }

    /** Vigil can be killed after a movie is saved, and before what it was made from is deleted. */
    @Test
    fun aMovieAlreadyInTheGalleryIsNotSavedTwice() = runTest {
        start().keep()
        library.saved = "Door" to movie.size.toLong()
        assertEquals(1, start().retry().saved.size)
        assertContentEquals(emptyArray(), videos.list())
        assertContentEquals(emptyArray(), unsavedFolder.list())
    }

    @Test
    fun whatIsLeftOfARecordingCutOffIsDeleted() = runTest {
        start().record()
        assertEquals(1, unsavedFolder.list()!!.size)
        start().retry()
        assertContentEquals(emptyArray(), unsavedFolder.list())
    }

    @Test
    fun aRecordingStillGoingIsLeftAlone() = runTest {
        val unsaved = start()
        val recording = unsaved.record()
        unsaved.retry()
        unsaved.deleteAll()
        library.isAlone = false
        val another = start()
        another.retry()
        another.deleteAll()
        recording.finish()
        assertSaved()
    }

    @Test
    fun onlyRecordingsAskedToBeAreKept() = runTest {
        val unsaved = start()
        library.isFull = true
        assertFailsWith<IOException> { unsaved.record().finish() }
        assertContentEquals(emptyArray(), unsavedFolder.list())
        assertEquals(0, unsaved.retry().kept)
    }

    @Test
    fun theirSizeIsKnownUntilTheyAreDeleted() = runTest {
        start().keep()
        val unsaved = start()
        assertEquals(unsavedFolder.listFiles()!!.sumOf { it.length() }, unsaved.observeSize().first())
        assertTrue(unsaved.observeSize().first() > 300)
        unsaved.deleteAll()
        assertEquals(0, unsaved.observeSize().first())
        assertContentEquals(emptyArray(), unsavedFolder.list())
        assertEquals(0, unsaved.retry().saved.size)
    }

    @Test
    fun theyStayOutOfBackups() = runTest {
        start().record()
        assertEquals(listOf(unsavedFolder.path), library.outOfBackups)
    }

    @Test
    fun aSecondVigilIsNotAlone() {
        val java = File(System.getProperty("java.home"), "bin/java").path
        val another = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), AnotherVigil::class.java.name, folder.path).redirectErrorStream(true)
        fun answer() = another.start().inputStream.bufferedReader().readText().trim()
        assertEquals("alone", answer())
        assertTrue(AnotherVigil.isAlone(folder.path))
        assertEquals("not alone", answer())
    }

    private inner class Library : MediaLibrary {
        var isFull = false
        var isAlone = true
        var free = Long.MAX_VALUE
        val outOfBackups = mutableListOf<String>()

        /** The start of the name and the size of a video that's in the gallery. */
        var saved: Pair<String, Long>? = null

        override val supportsRecording = true
        override suspend fun savePicture(fileName: String, jpeg: ByteArray): MediaLocation = error("unused")

        override suspend fun saveVideo(fileName: String, mimeType: String, write: (RawSink) -> Unit): MediaLocation {
            if (isFull) throw IOException("No space left on device")
            videos.resolve(fileName).outputStream().use { write(it.asSink()) }
            return MediaLocation.Folder(videos.path)
        }

        override fun findVideo(fileName: String, bytes: Long) =
            saved?.takeIf { (name, size) -> fileName.startsWith(name) && size == bytes }?.let { MediaLocation.Folder(videos.path) }

        override fun playVideo(fileName: String) = false
        override fun deleteVideo(fileName: String) = Unit
        override fun freeSpace() = free
        override fun ifAlone(directory: String, action: () -> Unit) {
            if (isAlone) action()
        }

        override fun keepOutOfBackups(directory: String) {
            outOfBackups += directory
        }
    }
}

/** Says whether it's alone in a folder, from a process of its own. */
internal object AnotherVigil {
    @JvmStatic
    fun main(args: Array<String>) = println(if (isAlone(args.single())) "alone" else "not alone")

    fun isAlone(folder: String): Boolean {
        var alone = false
        createMediaLibrary(object : PlatformContext() {}) {}.ifAlone(folder) { alone = true }
        return alone
    }
}
