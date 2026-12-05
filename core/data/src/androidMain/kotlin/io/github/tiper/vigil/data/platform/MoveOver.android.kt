package io.github.tiper.vigil.data.platform

import java.io.File
import kotlinx.io.IOException
import kotlinx.io.files.Path

internal actual fun renameOver(from: Path, target: Path, unsupported: UnsupportedOperationException) {
    // rename(2), which replaces the target in one step.
    if (!File(from.toString()).renameTo(File(target.toString()))) throw IOException("Can't move $from over $target")
}
