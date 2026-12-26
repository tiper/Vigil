package io.github.tiper.vigil.data.platform

import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest

class FileKeyValueStoreTest {
    private val directory = Files.createTempDirectory("vigil-store").toFile()
    private val store = FileKeyValueStore(directory.path)

    @AfterTest
    fun cleanUp() {
        directory.deleteRecursively()
    }

    @Test
    fun aWriteThatFailsLeavesNoTemporaryFile() = runTest {
        // A folder with something in it can't be replaced.
        File(directory, "cameras.json/in-the-way").mkdirs()

        assertFailsWith<IOException> { store.write("cameras.json", "[]") }

        assertEquals(listOf("cameras.json"), directory.list()?.toList())
    }
}
