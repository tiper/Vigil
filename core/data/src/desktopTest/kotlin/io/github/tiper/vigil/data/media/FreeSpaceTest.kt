package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.data.StorageLocation
import io.github.tiper.vigil.data.repository.DefaultFootageRepository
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
import kotlin.test.assertNotEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import org.junit.Assume.assumeTrue

/** Which disk the computer's own library asks, with a home folder of the test's. */
class FreeSpaceTest {
    private val home = createTempDirectory("vigil")

    /** Another file system than [home]'s, on any Mac or Linux; Windows has none to test with. Nothing is written there. */
    private val otherDisk = Path("/dev")

    private val library = computersLibrary(home.toFile())

    /** One of them is where videos go, depending on the system. */
    private val videos = listOf(home.resolve("Movies"), home.resolve("Videos"))

    @BeforeTest
    fun needsAnotherDisk() = assumeTrue("No $otherDisk here", otherDisk.exists())

    /** Not the one of File, which would follow a link and delete what's in [otherDisk]. */
    @OptIn(ExperimentalPathApi::class)
    @AfterTest
    fun cleanUp() {
        home.deleteRecursively()
    }

    @Test
    fun asksTheDiskTheVideosFolderLinksTo() {
        videos.forEach { it.createDirectory().resolve("Vigil").createSymbolicLinkPointingTo(otherDisk) }
        assertEquals(otherDisk.toFile().usableSpace, library.freeSpace())
    }

    @Test
    fun asksTheDiskTheVideosFolderWillBeOn() {
        videos.forEach { it.createSymbolicLinkPointingTo(otherDisk) }
        assertEquals(otherDisk.toFile().usableSpace, library.freeSpace())
    }

    @Test
    fun withoutAVideosFolderAsksTheHomeFoldersDisk() {
        assertNotEquals(0L, library.freeSpace())
    }

    @Test
    fun aLinkToADiskThatIsGoneIsPassedOver() {
        videos.forEach { it.createDirectory().resolve("Vigil").createSymbolicLinkPointingTo(home.resolve("gone")) }
        assertNotEquals(0L, library.freeSpace())
    }

    @Test
    fun footageAsksItsOwnDisk() = runTest {
        val own = home.resolve("own").createDirectory()
        val footage = DefaultFootageRepository(StorageLocation(own.toString()), library, Dispatchers.Unconfined)
        assertNotEquals(0L, footage.freeSpace(), "before there's any footage")
        own.resolve("footage").createSymbolicLinkPointingTo(otherDisk)
        assertEquals(otherDisk.toFile().usableSpace, footage.freeSpace())
    }
}
