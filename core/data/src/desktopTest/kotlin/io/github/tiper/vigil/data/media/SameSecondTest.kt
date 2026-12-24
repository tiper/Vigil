package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.data.StorageLocation
import io.github.tiper.vigil.data.repository.DefaultMediaRepository
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.SavedMedia
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest

/** What one camera saves twice in the same second, with the computer's own library, in a home folder of the test's. */
@OptIn(ExperimentalTime::class)
class SameSecondTest {
    private val folder = createTempDirectory("vigil").toFile()
    private val library = run {
        val home = System.setProperty("user.home", folder.path)
        try {
            createMediaLibrary(object : PlatformContext() {}) {}
        } finally {
            System.setProperty("user.home", home)
        }
    }
    private val media = DefaultMediaRepository(library, UnsavedRecordings(StorageLocation(folder.path), library, Dispatchers.Unconfined), Dispatchers.Unconfined)

    @AfterTest
    fun cleanUp() {
        folder.deleteRecursively()
    }

    private suspend fun save(jpeg: ByteArray): SavedMedia = media.startRecording("Door", PictureOrientation(), Instant.parse("2026-11-02T08:05:09Z"))
        .also { it.addFrame(jpeg, Duration.ZERO) }
        .finish()

    private fun files(extension: String): List<File> = folder.walk().filter { it.extension == extension }.toList()

    @Test
    fun bothVideosAreKept() = runTest {
        val saved = listOf(save(ByteArray(10)), save(ByteArray(20)))
        assertEquals(saved.map { it.fileName }.toSet(), files("mov").map { it.name }.toSet())
        assertEquals(2, files("mov").size)
    }

    @Test
    fun deletingOneLeavesTheOther() = runTest {
        val event = save(ByteArray(10))
        val clip = save(ByteArray(20))
        val movie = files("mov").single { it.name == clip.fileName }.readBytes()
        media.deleteVideo(event.fileName)
        assertContentEquals(movie, files("mov").single().readBytes())
    }

    /** An event still has the name of its video after the user deletes the file. */
    @Test
    fun aDeletedVideosNameIsNotUsedAgain() = runTest {
        val event = save(ByteArray(10))
        files("mov").single().delete()
        save(ByteArray(20))
        media.deleteVideo(event.fileName)
        assertEquals(1, files("mov").size)
    }

    /** More than two, as the first two could be in different seconds. */
    @Test
    fun everySnapshotIsKept() = runTest {
        repeat(3) { media.saveSnapshot("Door", ByteArray(10), PictureOrientation()) }
        assertEquals(3, files("jpg").size)
    }
}
