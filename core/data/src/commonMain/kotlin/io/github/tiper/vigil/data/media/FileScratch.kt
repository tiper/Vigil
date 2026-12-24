package io.github.tiper.vigil.data.media

import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/** Not used in browsers, which have no file system. */
internal class FileScratch(private val path: Path) : Scratch {
    private var sink: RawSink? = null

    override fun sink(): RawSink = SystemFileSystem.sink(path).also { sink = it }

    override fun source(): RawSource = SystemFileSystem.source(path)

    override val size: Long get() = SystemFileSystem.metadataOrNull(path)?.size ?: 0

    /** Closes the file first: a deleted file that's still open keeps its room on the disk. */
    override fun delete() {
        try {
            sink?.close()
        } finally {
            SystemFileSystem.delete(path, mustExist = false)
        }
    }
}

/** Whether `<directory>/<fileName>` is there and [bytes] long. */
internal fun hasFile(directory: Path, fileName: String, bytes: Long): Boolean = SystemFileSystem.metadataOrNull(Path(directory, fileName))?.size == bytes

/** Writes into `<directory>/<fileName>`, creating the directory first. If writing fails, even for want of memory, no part of the file is left. */
internal fun writeFile(directory: Path, fileName: String, write: (RawSink) -> Unit): Path {
    SystemFileSystem.createDirectories(directory)
    val path = Path(directory, fileName)
    // Outside the try: if it can't be opened, what's there is from an earlier save.
    val sink = SystemFileSystem.sink(path)
    try {
        sink.use(write)
    } catch (e: Throwable) {
        runCatching { SystemFileSystem.delete(path, mustExist = false) }.onFailure(e::addSuppressed)
        throw e
    }
    return path
}
