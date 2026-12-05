package io.github.tiper.vigil.data.platform

import kotlinx.io.files.Path
import kotlinx.io.files.SystemFileSystem

/**
 * Puts [from] in [target]'s place in one step, so a crash never leaves half of either behind.
 * Android before 8 lacks what kotlinx-io does this with, but its own rename is just as atomic.
 */
internal fun moveOver(from: Path, target: Path) {
    try {
        SystemFileSystem.atomicMove(from, target)
    } catch (e: UnsupportedOperationException) {
        renameOver(from, target, e)
    }
}

/** [moveOver] where kotlinx-io can't: rethrows [unsupported] where there's nothing else to try. */
internal expect fun renameOver(from: Path, target: Path, unsupported: UnsupportedOperationException)
