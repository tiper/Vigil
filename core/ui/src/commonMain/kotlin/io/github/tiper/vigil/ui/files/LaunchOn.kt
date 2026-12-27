package io.github.tiper.vigil.ui.files

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Runs [work] on [disk] and hands its result to [onDone] on this scope's own dispatcher, the main thread
 * for a composition's scope: a file on a cloud or network drive can be slow to reach.
 *
 * [work] runs to the end even if the scope is cancelled first, so leaving the screen doesn't leave a
 * picked file unwritten or half written; [onDone] is skipped then.
 */
internal fun <T> CoroutineScope.launchOn(disk: CoroutineDispatcher, work: suspend () -> T, onDone: (T) -> Unit): Job =
    // Undispatched, so it's on its way to [disk] before the scope can be cancelled.
    launch(start = CoroutineStart.UNDISPATCHED) { onDone(withContext(disk + NonCancellable) { work() }) }
