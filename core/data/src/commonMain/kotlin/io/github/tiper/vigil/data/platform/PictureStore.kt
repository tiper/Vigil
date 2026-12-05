package io.github.tiper.vigil.data.platform

import io.github.tiper.vigil.data.StorageLocation
import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readByteArray

/** Pictures kept by name, too big for a [KeyValueStore]. */
internal interface PictureStore {
    fun read(name: String): ByteArray?

    fun write(name: String, jpeg: ByteArray)

    fun delete(name: String)

    /** Every name in the store. */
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

    override fun delete(name: String) = SystemFileSystem.delete(Path(directory, name), mustExist = false)

    override fun names(): List<String> {
        val folder = Path(directory)
        return if (SystemFileSystem.exists(folder)) SystemFileSystem.list(folder).map { it.name } else emptyList()
    }
}
