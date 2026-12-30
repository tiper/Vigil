package io.github.tiper.vigil.data.media

import java.io.File
import kotlinx.io.IOException
import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

internal actual fun listFolder(folder: Path): Collection<Path> = SystemFileSystem.list(folder).ifEmpty {
    // Java gives null, not an empty list, for a folder it can't read.
    if (File(folder.toString()).list() == null) throw IOException("Can't read $folder")
    emptyList()
}
