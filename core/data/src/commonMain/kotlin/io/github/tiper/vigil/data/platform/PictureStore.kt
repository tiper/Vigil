package io.github.tiper.vigil.data.platform

import io.github.tiper.vigil.data.StorageLocation
import io.github.tiper.vigil.data.media.listFolder
import kotlinx.io.IOException
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

/** Pictures kept by name, too big for a [KeyValueStore]. */
internal interface PictureStore {
    /** `null` if it isn't there or can't be read, as when something else is in its place. */
    fun read(name: String): ByteArray?

    fun write(name: String, jpeg: ByteArray)

    /**
     * Fails if it's still there, or the store can't be listed to tell; so in a folder that can be entered but not
     * listed, deleting one that isn't there fails too.
     */
    fun delete(name: String)

    /** Every name in the store. Fails if they can't be listed, rather than giving none. */
    fun names(): List<String>
}

internal expect fun createPictureStore(location: StorageLocation): PictureStore

/** One file per picture inside [directory]. */
internal class FilePictureStore(private val directory: String) : PictureStore {
    override fun read(name: String): ByteArray? {
        val file = Path(directory, name)
        if (!SystemFileSystem.exists(file)) return null
        // Gone since, not allowed, or not a file: an event shows no picture rather than crashing Vigil.
        return try {
            SystemFileSystem.source(file).buffered().use { it.readByteArray() }
        } catch (_: IOException) {
            null
        }
    }

    override fun write(name: String, jpeg: ByteArray) {
        SystemFileSystem.createDirectories(Path(directory))
        SystemFileSystem.sink(Path(directory, name)).buffered().use { it.write(jpeg) }
    }

    override fun delete(name: String) {
        val file = Path(directory, name)
        if (SystemFileSystem.exists(file)) {
            SystemFileSystem.delete(file, mustExist = false)
        } else if (name in names()) {
            // In a folder Vigil can list but not enter, a picture can't be seen, and would pass for deleted.
            throw IOException("Can't delete $name")
        }
    }

    override fun names(): List<String> {
        val folder = Path(directory)
        return if (SystemFileSystem.exists(folder)) listFolder(folder).map { it.name } else emptyList()
    }
}
