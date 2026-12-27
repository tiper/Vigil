package io.github.tiper.vigil.ui.files

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Reads each picked file on [disk] and hands over only the latest pick: a slow read of an earlier
 * file, from a cloud drive say, mustn't land after a later one and import the wrong cameras.
 */
internal class LatestRead(private val scope: CoroutineScope, private val disk: CoroutineDispatcher) {
    private var latest: Job? = null

    fun start(read: suspend () -> String?, onRead: (String?) -> Unit) {
        latest?.cancel()
        latest = scope.launch { onRead(withContext(disk) { read() }) }
    }
}
