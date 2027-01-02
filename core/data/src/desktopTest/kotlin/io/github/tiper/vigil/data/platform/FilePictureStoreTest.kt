package io.github.tiper.vigil.data.platform

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlinx.io.IOException
import org.junit.Assume.assumeFalse

class FilePictureStoreTest {
    private val root = Files.createTempDirectory("vigil-pictures").toFile()
    private val folder = File(root, "motion-events")
    private val pictures = FilePictureStore(folder.path)

    @AfterTest
    fun cleanUp() {
        folder.setReadable(true)
        folder.setExecutable(true)
        root.deleteRecursively()
    }

    @Test
    fun aFolderWithoutPermissionToReadItIsNotTakenForAnEmptyOne() {
        pictures.write("a.jpg", byteArrayOf(1))
        folder.setReadable(false)
        // Root reads it all the same, and Windows doesn't take reading away this way.
        assumeFalse("The folder can still be read", folder.list() != null)

        assertFailsWith<IOException> { pictures.names() }

        folder.setReadable(true)
        assertEquals(listOf("a.jpg"), pictures.names())
    }

    @Test
    fun aPictureThatCannotBeSeenIsNotTakenForDeleted() {
        pictures.write("a.jpg", byteArrayOf(1))
        // In a folder Vigil can't enter, the picture can't even be seen, so deleting it would pass for done.
        folder.setReadable(false)
        folder.setExecutable(false)
        assumeFalse("The folder can still be read", folder.list() != null)

        assertFailsWith<IOException> { pictures.delete("a.jpg") }

        folder.setReadable(true)
        folder.setExecutable(true)
        assertEquals(listOf("a.jpg"), pictures.names())
    }

    @Test
    fun aPictureInAFolderThatCanBeListedButNotEnteredIsNotTakenForDeleted() {
        pictures.write("a.jpg", byteArrayOf(1))
        folder.setExecutable(false)
        assumeFalse("The folder can still be entered", File(folder, "a.jpg").exists())

        assertFailsWith<IOException> { pictures.delete("a.jpg") }

        folder.setExecutable(true)
        assertEquals(listOf("a.jpg"), pictures.names())
    }

    @Test
    fun aPictureThatCannotBeReadIsNone() {
        pictures.write("b.jpg", byteArrayOf(1))
        // Something that isn't a file where the picture should be: it's there, but reading it fails, even for root.
        File(folder, "a.jpg").mkdir()

        assertNull(pictures.read("a.jpg"))
        assertEquals(1, pictures.read("b.jpg")?.single())
    }

    @Test
    fun aPictureWithoutPermissionToReadItIsNone() {
        pictures.write("a.jpg", byteArrayOf(1))
        val file = File(folder, "a.jpg")
        file.setReadable(false)
        // Root reads it all the same, and Windows doesn't take reading away this way.
        assumeFalse("The picture can still be read", file.canRead())

        assertNull(pictures.read("a.jpg"))
    }

    @Test
    fun deletingAPictureThatIsNotThereIsFine() {
        pictures.delete("a.jpg")
        pictures.write("b.jpg", byteArrayOf(1))
        pictures.delete("a.jpg")
        assertEquals(listOf("b.jpg"), pictures.names())
    }
}
