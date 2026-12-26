package io.github.tiper.vigil.data.media

import android.content.Context
import android.content.ContextWrapper
import io.github.tiper.vigil.domain.service.VideoSound
import java.io.File
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.Path
import kotlin.io.path.createDirectory
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.createTempDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import org.junit.Assume.assumeTrue

/** Which disk Android's library asks, with shared storage and a cache of the test's. */
class AndroidFreeSpaceTest {
    private val app = createTempDirectory("vigil")
    private val cache = app.resolve("cache").createDirectory()

    /** Another file system than [app]'s, as an SD card the phone has moved shared storage onto. Nothing is written there. */
    private val otherDisk = Path("/dev")

    @BeforeTest
    fun needsAnotherDisk() = assumeTrue("No $otherDisk here", otherDisk.exists())

    /** Not the one of File, which would follow a link and delete what's in [otherDisk]. */
    @OptIn(ExperimentalPathApi::class)
    @AfterTest
    fun cleanUp() {
        app.deleteRecursively()
    }

    @Test
    fun asksSharedStorageWhereVideosAreSaved() {
        val movies = app.resolve("Movies").createSymbolicLinkPointingTo(otherDisk)
        assertEquals(otherDisk.toFile().usableSpace, library(movies.toFile()).freeSpace())
    }

    @Test
    fun withoutSharedStorageAsksTheCache() {
        // On another disk than the one the build writes to, so what it has free can't change between the two reads.
        val linkedCache = app.resolve("linkedCache").createSymbolicLinkPointingTo(otherDisk)
        assertEquals(otherDisk.toFile().usableSpace, library(sharedMovies = null, linkedCache.toFile()).freeSpace())
    }

    @Test
    fun aFolderOfVigilsOwnAsksItsOwnDisk() {
        val footage = app.resolve("footage").createSymbolicLinkPointingTo(otherDisk)
        assertEquals(otherDisk.toFile().usableSpace, library(sharedMovies = null).freeSpace(footage.toString()))
    }

    private fun library(sharedMovies: File?, cache: File = this.cache.toFile()) = createMediaLibrary(PhoneWithStorage(sharedMovies, cache), {}, VideoSound.Separate)

    /** Only what the library asks about storage; the rest of Android isn't there in a JVM test. */
    private class PhoneWithStorage(private val movies: File?, private val cache: File) : ContextWrapper(null) {
        override fun getApplicationContext(): Context = this

        override fun getExternalFilesDir(type: String?): File? = movies

        override fun getCacheDir(): File = cache
    }
}
