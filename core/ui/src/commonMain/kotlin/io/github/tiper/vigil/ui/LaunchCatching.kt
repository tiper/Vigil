package io.github.tiper.vigil.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Launches [block] in [viewModelScope], handing a failure, such as a write to a full disk, to
 * [onFailure] instead of crashing the app. The failure is noted for the log either way, so a
 * mistake in the code isn't lost. Cancellation still goes through.
 */
fun ViewModel.launchCatching(onFailure: (Throwable) -> Unit = {}, block: suspend CoroutineScope.() -> Unit): Job =
    viewModelScope.launch {
        catching { block() }.onFailure {
            Diagnostics.problem(it, "ui")
            onFailure(it)
        }
    }
