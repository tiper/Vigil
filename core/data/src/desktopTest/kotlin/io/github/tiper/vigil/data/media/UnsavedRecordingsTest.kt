package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.data.StorageLocation
import io.github.tiper.vigil.data.repository.DefaultMediaRepository
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.repository.Recording
import io.github.tiper.vigil.domain.repository.RecordingKeptException
import io.github.tiper.vigil.domain.repository.UnsavedRecordingRepository.Retried
import io.github.tiper.vigil.domain.service.VideoSound
import java.io.File
import java.nio.channels.FileChannel
import java.nio.file.Paths
import java.nio.file.StandardOpenOption
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertIsNot
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.io.Buffer
import kotlinx.io.IOException
import kotlinx.io.RawSink
import kotlinx.io.files.Path
import kotlinx.io.readByteArray
import org.junit.Assume.assumeFalse

@OptIn(ExperimentalTime::class, ExperimentalCoroutinesApi::class)
class UnsavedRecordingsTest {
    private val folder = createTempDirectory("vigil").toFile()
    private val unsavedFolder = folder.resolve("unsaved")
    private val videos = folder.resolve("videos").apply { mkdir() }
    private val library = Library()

    /** Kept, as Vigil keeps its own: the lock goes with it. */
    private val computer = createMediaLibrary(object : PlatformContext() {}, onVideoClosed = {}, VideoSound.Separate)

    @AfterTest
    fun cleanUp() {
        folder.deleteRecursively()
    }

    /** What Vigil has each time it starts. */
    private fun start() = UnsavedRecordings(StorageLocation(folder.path), library, Dispatchers.Unconfined)

    private suspend fun UnsavedRecordings.record(): Recording = DefaultMediaRepository(library, this, Dispatchers.Unconfined)
        .startRecording("Door", PictureOrientation())
        .also { recording -> repeat(3) { recording.addFrame(ByteArray(100) { _ -> it.toByte() }, (it * 40).milliseconds) } }

    /** @return the name it's kept as. */
    private suspend fun UnsavedRecordings.keep(): String {
        library.isFull = true
        val kept = assertFailsWith<RecordingKeptException> { record().finish(keepUnsaved = true) }
        library.isFull = false
        return kept.fileName
    }

    /** One that was saved, by a Vigil killed before it could delete what the movie was made from. */
    private suspend fun keepThoughSaved() {
        start().keep()
        val copy = folder.resolve("copy")
        unsavedFolder.copyRecursively(copy)
        assertEquals(1, start().retry().saved.size)
        copy.copyRecursively(unsavedFolder)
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

    private fun samples() = unsavedFolder.listFiles()!!.filter { it.name.endsWith(".samples") }

    /** Makes it impossible to delete on any system: a folder with something in it. */
    private fun File.stick() = assertTrue(delete() && resolve("in use").mkdirs())

    private val Retried.counts get() = Triple(saved.size, kept, lost)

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
    fun aRecordingWithNowhereToKeepItIsStillSaved() = runTest {
        val recording = start().record()
        // A folder where its header would go: it can't be written, on any system.
        assertTrue(File(unsavedFolder, samples().single().name.replace(".samples", ".part")).resolve("in use").mkdirs())
        recording.finish(keepUnsaved = true)
        assertContentEquals(movie, videos.listFiles()!!.single().readBytes())
        assertEquals(emptyList(), samples())
    }

    @Test
    fun aRecordingThatCanBeNeitherKeptNorSavedIsDeleted() = runTest {
        val recording = start().record()
        assertTrue(File(unsavedFolder, samples().single().name.replace(".samples", ".part")).resolve("in use").mkdirs())
        library.isFull = true
        val failed = assertFails { recording.finish(keepUnsaved = true) }
        assertIsNot<RecordingKeptException>(failed)
        assertEquals(1, failed.suppressedExceptions.size, "why it couldn't be kept")
        assertEquals(emptyList(), samples())
        assertContentEquals(emptyArray(), videos.list())
    }

    @Test
    fun aRecordingIsSavedAsTheNameItWasKeptAs() = runTest {
        val unsaved = start()
        val name = unsaved.keep()
        assertEquals(listOf(name), unsaved.retry().saved.map { it.fileName })
        assertEquals(listOf(name), videos.list()!!.toList())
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

    @Test
    fun aMovieAlreadySavedIsNotSavedAgain() = runTest {
        keepThoughSaved()
        library.free = 0
        library.isFull = true
        assertEquals(Triple(1, 0, 0), start().retry().counts)
        assertSaved()
    }

    @Test
    fun aMovieAlreadySavedOutlivesTheWeek() = runTest {
        keepThoughSaved()
        age(days = 8)
        library.isFull = true
        assertEquals(Triple(1, 0, 0), start().retry().counts)
        assertSaved()
    }

    @Test
    fun oneThatIsSavedButCannotBeDeletedCountsAsSavedOnce() = runTest {
        start().keep()
        val unsaved = start()
        library.onSaved = { samples().single().stick() }
        assertEquals(Triple(1, 0, 0), unsaved.retry().counts)
        assertTrue(samples().single().exists())
        assertEquals(Triple(0, 0, 0), unsaved.retry().counts)
    }

    @Test
    fun oneThatIsLostButCannotBeDeletedCountsAsLostOnce() = runTest {
        start().keep()
        age(days = 8)
        val unsaved = start()
        samples().single().stick()
        assertEquals(Triple(0, 0, 1), unsaved.retry().counts)
        assertEquals(Triple(0, 0, 0), unsaved.retry().counts)
    }

    @Test
    fun oneThatCannotBeDeletedCountsUntilItCanAndHoldsUpNoOther() = runTest {
        val unsaved = start()
        unsaved.keep()
        val stuck = samples().single()
        unsaved.keep()
        stuck.stick()
        assertFailsWith<IOException> { unsaved.deleteAll() }
        assertEquals(listOf(stuck.name), unsavedFolder.list()!!.toList())
        assertTrue(unsaved.observeSize().first() > 300)
        stuck.resolve("in use").delete()
        unsaved.deleteAll()
        assertEquals(0, unsaved.observeSize().first())
        assertContentEquals(emptyArray(), unsavedFolder.list())
    }

    /** As on a full disk. */
    @Test
    fun aFolderThatCannotBeMadeCountsAsEmptyUntilItCan() = runTest {
        start().keep()
        val aside = folder.resolve("aside")
        assertTrue(unsavedFolder.renameTo(aside))
        unsavedFolder.writeText("in the way")
        val unsaved = start()
        assertEquals(0, unsaved.observeSize().first())
        unsaved.deleteAll()
        assertTrue(unsavedFolder.delete() && aside.renameTo(unsavedFolder))
        assertEquals(1, unsaved.retry().saved.size)
    }

    @Test
    fun aFolderThatCannotBeReadIsLookedAtAgainAndRecordingGoesOn() = runTest {
        library.lock = computer
        start().keep()
        val unsaved = start()
        lateinit var recording: Recording
        unreadable(unsavedFolder) {
            assertEquals(Triple(0, 0, 0), unsaved.retry().counts)
            unsaved.record().finish(keepUnsaved = true)
            recording = unsaved.record()
        }
        assertTrue(unsaved.observeSize().first() > 300)
        assertEquals(1, unsaved.retry().saved.size)
        // Not taken for what's left of one cut off.
        recording.finish(keepUnsaved = true)
        assertEquals(3, videos.list()!!.size)
        assertContentEquals(emptyArray(), unsavedFolder.list())
    }

    @Test
    fun deletingThemWhileTheirFolderCannotBeReadFailsAndDeletesThemOnceItCan() = runTest {
        library.lock = computer
        start().keep()
        val unsaved = start()
        unreadable(unsavedFolder) { assertFailsWith<IOException> { unsaved.deleteAll() } }
        assertEquals(2, unsavedFolder.list()!!.size)
        unsaved.deleteAll()
        assertContentEquals(emptyArray(), unsavedFolder.list())
    }

    @Test
    fun oneThatCannotBeDeletedWhileTheirFolderCannotBeReadKeepsBothReasons() = runTest {
        library.lock = computer
        start().keep()
        val earlier = samples().single()
        val unsaved = start()
        unreadable(unsavedFolder) {
            unsaved.keep()
            unsavedFolder.setReadable(true)
            samples().single { it != earlier }.stick()
            unsavedFolder.setReadable(false)
            val failed = assertFailsWith<IOException> { unsaved.deleteAll() }
            val reasons = listOf(failed) + failed.suppressed
            assertEquals(2, reasons.size)
            assertTrue(reasons.any { it.message.orEmpty().startsWith("Can't list") })
        }
    }

    /** Takes reading [folder] away while [block] runs, skipping the test where that can't be done. */
    private inline fun unreadable(folder: File, block: () -> Unit) {
        folder.setReadable(false)
        try {
            // Root reads it all the same, and Windows doesn't take reading away this way.
            assumeFalse("The folder can still be read", folder.list() != null)
            block()
        } finally {
            folder.setReadable(true)
        }
    }

    /** Vigil can be killed while it waits. */
    @Test
    fun aRecordingThatEndsWhileAnotherIsSavedCanAlreadyBeKept() = runTest {
        val unsaved = start()
        unsaved.keep()
        val recording = unsaved.record()
        library.saving = CompletableDeferred()
        val retry = launch { unsaved.retry() }
        val finish = launch { recording.finish(keepUnsaved = true) }
        runCurrent()
        assertEquals(2, unsavedFolder.list()!!.count { it.endsWith(".header") })
        library.saving!!.complete(Unit)
        joinAll(retry, finish)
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

    /**
     * Left alone, as one still going would be, but they take room all the same: they count toward the limit checked before each
     * motion event's video is kept, which the last one kept can still go past.
     */
    @Test
    fun anotherVigilsCountOnTheDisk() = runTest {
        val first = start()
        first.keep()
        library.isAlone = false
        val another = start()
        another.keep()
        assertEquals(unsavedFolder.listFiles()!!.sumOf { it.length() }, another.sizeOnDisk())
        assertEquals(2, samples().size)
    }

    @Test
    fun aVigilCountsOnesOpenedAfterIt() = runTest {
        val first = start()
        first.keep()
        library.isAlone = false
        start().keep()
        assertEquals(unsavedFolder.listFiles()!!.sumOf { it.length() }, first.sizeOnDisk())
    }

    /** One still being saved isn't kept, and a Vigil that's alone knows each it keeps. */
    @Test
    fun aLoneVigilCountsOnlyWhatItKeepsOnTheDisk() = runTest {
        val unsaved = start()
        unsaved.keep()
        val kept = unsaved.observeSize().first()
        library.saving = CompletableDeferred()
        val finish = launch { unsaved.record().finish(keepUnsaved = true) }
        runCurrent()
        assertEquals(2, unsavedFolder.list()!!.count { it.endsWith(".header") })
        assertEquals(kept, unsaved.sizeOnDisk())
        library.saving!!.complete(Unit)
        finish.join()
    }

    @Test
    fun anotherVigilsCountEvenWhereTheFolderCannotBeReadLater() = runTest {
        start().keep()
        library.isAlone = false
        val another = start()
        val kept = another.keep().let { another.observeSize().first() }
        unreadable(unsavedFolder) { assertEquals(kept, another.sizeOnDisk()) }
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

    /** With the computer's own library, in a home folder of the test's. */
    @Test
    fun aComputerFindsASavedVideo() = runTest {
        val library = computersLibrary(home = folder)
        assertNull(library.findVideo("Door.mov", 3))
        val saved = library.saveVideo("Door.mov", MOVIE) { it.write(Buffer().apply { write(ByteArray(3)) }, 3) }
        assertEquals(saved, library.findVideo("Door.mov", 3))
        assertNull(library.findVideo("Door.mov", 4))
    }

    @Test
    fun aSecondVigilIsNotAlone() {
        assertEquals("alone", askAnotherVigil())
        assertTrue(AnotherVigil.isAlone(computer, unsavedFolder.path))
        assertEquals("not alone", askAnotherVigil())
    }

    @Test
    fun aVigilCanAskAgainWhetherItIsAlone() {
        assertTrue(AnotherVigil.isAlone(computer, unsavedFolder.path))
        assertTrue(AnotherVigil.isAlone(computer, unsavedFolder.path))
        assertEquals("not alone", askAnotherVigil())
    }

    /** Or one could come in just as this Vigil goes back to its share, find itself alone, and delete what this one is recording. */
    @Test
    fun aVigilAskingAgainKeepsOthersOutMeanwhile() {
        assertTrue(AnotherVigil.isAlone(computer, unsavedFolder.path))
        var meanwhile = ""
        computer.ifAlone(unsavedFolder.path) { meanwhile = ask(Doorway::class.java, "${unsavedFolder.path}.lock") }
        assertEquals("kept out", meanwhile)
        assertEquals("not alone", askAnotherVigil())
    }

    @Test
    fun aSecondVigilIsNotAloneEvenIfTheFirstCouldNotLoad() {
        assertFailsWith<IOException> {
            computer.ifAlone(unsavedFolder.path) { throw IOException("Can't list the folder") }
        }
        assertEquals("not alone", askAnotherVigil())
    }

    private fun askAnotherVigil(): String = ask(AnotherVigil::class.java, unsavedFolder.path)

    /** What [main]'s `main` says about [file], from a process of its own. */
    private fun ask(main: Class<*>, file: String): String {
        val java = File(System.getProperty("java.home"), "bin/java").path
        return ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), main.name, file)
            .redirectErrorStream(true).start().inputStream.bufferedReader().readText().trim()
    }

    private inner class Library : MediaLibrary {
        var isFull = false
        var isAlone = true

        /** Whose lock tells whether it's alone, as the computer's; none if `null`. */
        var lock: MediaLibrary? = null
        var free = Long.MAX_VALUE
        val outOfBackups = mutableListOf<String>()

        /** Saving waits for this. */
        var saving: CompletableDeferred<Unit>? = null
        var onSaved = {}

        override val supportsRecording = true
        override suspend fun savePicture(fileName: String, jpeg: ByteArray): MediaLocation = error("unused")

        override suspend fun saveVideo(fileName: String, mimeType: String, write: (RawSink) -> Unit): MediaLocation {
            saving?.await()
            writeFile(Path(videos.path), fileName) { if (isFull) throw IOException("No space left on device") else write(it) }
            onSaved()
            return MediaLocation.Folder(videos.path)
        }

        override fun findVideo(fileName: String, bytes: Long) =
            if (hasFile(Path(videos.path), fileName, bytes)) MediaLocation.Folder(videos.path) else null

        override fun playVideo(fileName: String) = false
        override fun deleteVideo(fileName: String) = Unit
        override fun freeSpace() = free
        override fun ifAlone(directory: String, action: () -> Unit) {
            val lock = lock
            if (!isAlone) return
            if (lock != null) lock.ifAlone(directory, action) else action()
        }

        override fun keepOutOfBackups(directory: String) {
            outOfBackups += directory
        }
    }
}

/** Says whether it's alone in a folder, from a process of its own. */
internal object AnotherVigil {
    @JvmStatic
    fun main(args: Array<String>) = println(if (isAlone(createMediaLibrary(object : PlatformContext() {}, onVideoClosed = {}, VideoSound.Separate), args.single())) "alone" else "not alone")

    fun isAlone(library: MediaLibrary, folder: String): Boolean {
        var alone = false
        library.ifAlone(folder) { alone = true }
        return alone
    }
}

/** Says whether another Vigil would be let in through a lock file's first byte now, from a process of its own, without waiting. */
internal object Doorway {
    @JvmStatic
    fun main(args: Array<String>) = FileChannel.open(Paths.get(args.single()), StandardOpenOption.CREATE, StandardOpenOption.READ, StandardOpenOption.WRITE).use {
        println(if (it.tryLock(0, 1, false) == null) "kept out" else "let in")
    }
}
