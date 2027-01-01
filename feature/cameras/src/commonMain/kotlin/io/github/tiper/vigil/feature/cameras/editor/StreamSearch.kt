package io.github.tiper.vigil.feature.cameras.editor

import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DetectedStream
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.domain.model.StreamDetection
import io.github.tiper.vigil.domain.model.hostAndPort
import io.github.tiper.vigil.domain.model.isWorking
import io.github.tiper.vigil.domain.usecase.DetectCameraStreamsUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Finding the camera's streams from its address and sign-in, and choosing one, for the editor
 * whose state is [state]. Every change goes through [edit], so the editor's rules hold.
 *
 * @param scope where a search runs.
 * @param found the camera the scan found, which is asked where it was found while its host stays.
 */
internal class StreamSearch(
    private val scope: CoroutineScope,
    private val state: StateFlow<CameraEditorUiState>,
    private val edit: ((CameraEditorUiState) -> CameraEditorUiState) -> Unit,
    private val detectStreams: DetectCameraStreamsUseCase,
    private val found: DiscoveredDevice?,
) {
    private var detecting: Job? = null

    fun detect() {
        // A pasted address's own sign-in goes in the fields for it, in place of what they hold, so the camera is saved with it.
        edit { it.copy(form = it.form.withSignInApart()) }
        val form = state.value.form
        if (form.address.isBlank()) return
        detecting?.cancel()
        edit {
            // What the last search filled in goes with it; what the user typed stays.
            val filled = it.streams.map { stream -> stream.source.url }.toSet()
            it.copy(
                isDetecting = true,
                trying = null,
                detection = null,
                selectedStream = null,
                unfound = emptySet(),
                form = it.form.copy(
                    url = it.form.url.takeIf { url -> url.trim() !in filled }.orEmpty(),
                    previewUrl = it.form.previewUrl.takeIf { url -> url.trim() !in filled }.orEmpty(),
                ),
            )
        }
        detecting = scope.launch {
            val detection = catching {
                detectStreams(form.address, form.port.toIntOrNull(), Credentials(form.username.trim(), form.password), form.foundDeviceService) { number, of ->
                    edit { it.copy(trying = Trying(number, of)) }
                }
            }.getOrElse {
                // Whatever went wrong, the search ends rather than spinning on.
                StreamDetection.Unreachable(it.message.orEmpty())
            }
            edit { it.copy(isDetecting = false, trying = null, detection = detection) }
            val best = (detection as? StreamDetection.Found)?.streams?.first()
            when {
                best != null && best.isWorking -> {
                    select(best)
                    // A smaller stream that was tried and failed is said so; a camera with just one has nothing missing.
                    val failedSub = detection.streams.any { it.channel == best.channel && it != best && !it.isWorking }
                    if (failedSub) edit { if (it.form.previewUrl.isBlank()) it.copy(unfound = setOf(StreamRole.Grids)) else it }
                }
                // Nothing that played: rather an empty field the user fills than a guess that misleads them.
                detection is StreamDetection.Found || detection is StreamDetection.NotFound -> edit {
                    it.copy(
                        unfound = setOf(StreamRole.FullScreen, StreamRole.Grids),
                        form = if (it.form.url.isBlank()) it.form.copy(protocol = Protocol.Rtsp) else it.form,
                    )
                }
            }
        }
    }

    /** The ONVIF address the scan [found], unless another host was typed since: that's another camera, not to be sent this one's sign-in. */
    private val CameraForm.foundDeviceService: String?
        get() = found?.takeIf { it.isOnvif && hostOf(it.url) == hostOf(address) }?.url

    /** Ends the search under way, leaving the state to the caller. */
    fun cancel() {
        detecting?.cancel()
    }

    /** Ends the search under way and says so, leaving what's in the form; [cancel] leaves saying it to the caller. */
    fun stop() {
        detecting?.cancel()
        edit { it.copy(isDetecting = false, trying = null) }
    }

    fun select(stream: DetectedStream) {
        edit {
            // A main stream shows in grids through the camera's smaller one, when it has one.
            val sub = it.streams
                .firstOrNull { other -> other.isSubStream && other.channel == stream.channel && other.source.protocol == stream.source.protocol }
                ?.takeIf { !stream.isSubStream }
            // Found without a sign-in, yet given one for the stream, which won't play without it.
            val signIn = stream.credentials?.takeIf { _ -> it.form.username.isBlank() }
            it.suggestingAName(stream).copy(
                form = it.form.copy(
                    protocol = stream.source.protocol,
                    url = stream.source.url,
                    previewUrl = sub?.source?.url.orEmpty(),
                    username = signIn?.username ?: it.form.username,
                    password = signIn?.password ?: it.form.password,
                ),
                selectedStream = stream,
                onvif = stream.onvif,
                errors = emptySet(),
            )
        }
    }

    fun findAnother() {
        if (state.value.isSaving) return
        edit {
            it.copy(
                form = it.form.copy(url = "", previewUrl = ""),
                suggestedName = null,
                errors = emptySet(),
            ).withoutWhatWasFound()
        }
    }
}

/** A camera with no name yet is called what it says it is, else the brand whose address it answered, else its address, which as pasted may hold a password. */
internal fun CameraEditorUiState.suggestingAName(stream: DetectedStream? = null): CameraEditorUiState = if (name.isNotBlank()) this else copy(
    suggestedName = model?.toString()?.ifEmpty { null } ?: stream?.name?.takeIf { stream.onvif == null } ?: hostAndPort(form.address).first,
)
