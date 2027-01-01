package io.github.tiper.vigil.feature.cameras.editor

import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.WebPtzBrand
import io.github.tiper.vigil.domain.usecase.FindWebPtzUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Finding or choosing the web interface that turns the camera, for the editor whose state is
 * [state]. Every change goes through [edit], so the editor's rules hold.
 *
 * @param scope where a search runs.
 */
internal class WebControlsFinder(
    private val scope: CoroutineScope,
    private val state: StateFlow<CameraEditorUiState>,
    private val edit: ((CameraEditorUiState) -> CameraEditorUiState) -> Unit,
    private val findWebPtz: FindWebPtzUseCase,
) {
    private var finding: Job? = null

    fun choose(brand: WebPtzBrand?) {
        finding?.cancel()
        val address = state.value.cameraAddress
        edit {
            it.copy(
                form = it.form.copy(webPtz = brand?.let { findWebPtz.usual(brand, address) }),
                // Chosen by hand, even as none: what a move of the address left out doesn't come back over it.
                leftWebPtz = null,
                webPtzSearch = null,
            )
        }
    }

    fun find() {
        val form = state.value.form
        val address = state.value.cameraAddress
        if (address.isBlank()) return
        finding?.cancel()
        edit { it.copy(webPtzSearch = WebPtzSearch.Searching) }
        finding = scope.launch {
            val found = catching { findWebPtz(address, Credentials(form.username.trim(), form.password)) }.getOrNull()
            edit {
                if (found == null) it.copy(webPtzSearch = WebPtzSearch.NotFound) else it.copy(form = it.form.copy(webPtz = found), webPtzSearch = null)
            }
        }
    }

    fun updateUrl(url: String) {
        edit { it.copy(form = it.form.copy(webPtz = it.form.webPtz?.copy(url = url))) }
    }

    /** Ends the search under way, leaving the state to the caller. */
    fun cancel() {
        finding?.cancel()
    }

    /** Where the camera is: the address typed to find it, which may say it's on HTTPS, or its stream's where that's another host. */
    private val CameraEditorUiState.cameraAddress: String
        get() = form.address.takeIf { it.isNotBlank() && hostOf(it) == host } ?: form.url
}
