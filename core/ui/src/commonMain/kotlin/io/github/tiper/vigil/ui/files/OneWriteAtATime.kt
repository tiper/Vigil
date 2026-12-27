package io.github.tiper.vigil.ui.files

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val writes = Mutex()

/**
 * Runs [write] once no other is running, in the order they came. Each write empties its file first,
 * so two at once on the same file, on a slow drive say, could leave the start of one followed by the
 * end of the other.
 */
internal suspend fun <T> oneWriteAtATime(write: suspend () -> T): T = writes.withLock { write() }
