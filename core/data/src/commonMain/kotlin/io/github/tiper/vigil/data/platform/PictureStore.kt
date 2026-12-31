package io.github.tiper.vigil.data.platform

import io.github.tiper.vigil.data.StorageLocation
import io.github.tiper.vigil.data.media.listFolder
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

/** Pictures kept by name, too big for a [KeyValueStore]. */
internal interface PictureStore {
    fun read(name: String): ByteArray?

    fun write(name: String, jpeg: ByteArray)

    /** Fails if it may still be there, as when the store can't be listed. */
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
        return SystemFileSystem.source(file).buffered().use { it.readByteArray() }
    }

    override fun write(name: String, jpeg: ByteArray) {
        SystemFileSystem.createDirectories(Path(directory))
        SystemFileSystem.sink(Path(directory, name)).buffered().use { it.write(jpeg) }
    }

    override fun delete(name: String) {
        val file = Path(directory, name)
        // In a folder that can't be read, a picture can't be seen either, and would pass for deleted.
        if (SystemFileSystem.exists(file)) SystemFileSystem.delete(file, mustExist = false) else names()
    }

    override fun names(): List<String> {
        val folder = Path(directory)
        return if (SystemFileSystem.exists(folder)) listFolder(folder).map { it.name } else emptyList()
    }
}
