package io.github.tiper.vigil.data.media

import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem
import kotlinx.io.files.SystemTemporaryDirectory
import kotlin.random.Random

/** Not used in browsers, which have no file system. */
internal class FileScratch(private val path: Path = Path(SystemTemporaryDirectory, "vigil-${Random.nextLong().toULong()}.tmp")) : Scratch {
    override fun sink(): RawSink = SystemFileSystem.sink(path)

    override fun source(): RawSource = SystemFileSystem.source(path)

    override val size: Long get() = SystemFileSystem.metadataOrNull(path)?.size ?: 0

    override fun delete() = SystemFileSystem.delete(path, mustExist = false)
}

/** Writes into `<directory>/<fileName>`, creating the directory first. */
internal fun writeFile(directory: Path, fileName: String, write: (RawSink) -> Unit): Path {
    SystemFileSystem.createDirectories(directory)
    val path = Path(directory, fileName)
    try {
        SystemFileSystem.sink(path).use(write)
    } catch (e: Exception) {
        SystemFileSystem.delete(path, mustExist = false)
        throw e
    }
    return path
}
