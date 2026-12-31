package io.github.tiper.vigil.data.media

import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

// Left to kotlinx-io: the empty listing is only known to happen on the JVM.
internal actual fun listFolder(folder: Path): Collection<Path> = SystemFileSystem.list(folder)
