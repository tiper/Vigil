package io.github.tiper.vigil.data.platform

import kotlinx.io.buffered
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.readString
import kotlinx.io.writeString

/** One file per key inside [directory]. Used on every platform that has a file system. */
internal class FileKeyValueStore(private val directory: String) : KeyValueStore {

    override suspend fun read(key: String): String? {
        val file = Path(directory, key)
        if (!SystemFileSystem.exists(file)) return null
        return SystemFileSystem.source(file).buffered().use { it.readString() }
    }

    override suspend fun write(key: String, value: String) {
        SystemFileSystem.createDirectories(Path(directory))
        // Write to a temp file first so a crash never leaves a half-written file behind.
        val temp = Path(directory, "$key.tmp")
        try {
            SystemFileSystem.sink(temp).buffered().use { it.writeString(value) }
            moveOver(temp, Path(directory, key))
        } catch (e: Throwable) {
            // On a full disk it would take the room needed to undo whatever this write was part of.
            runCatching { SystemFileSystem.delete(temp, mustExist = false) }
            throw e
        }
    }

    override suspend fun delete(key: String) {
        SystemFileSystem.delete(Path(directory, key), mustExist = false)
    }
}
