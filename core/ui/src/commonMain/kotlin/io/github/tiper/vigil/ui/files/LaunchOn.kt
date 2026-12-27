package io.github.tiper.vigil.ui.files

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Runs [work] on [disk] and hands its result to [onDone] on this scope's own dispatcher, the main thread
 * for a composition's scope: a file on a cloud or network drive can be slow to reach.
 */
internal fun <T> CoroutineScope.launchOn(disk: CoroutineDispatcher, work: suspend () -> T, onDone: (T) -> Unit): Job =
    launch { onDone(withContext(disk) { work() }) }
