package io.github.tiper.vigil.feature.viewer

import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraSpeaker
import io.github.tiper.vigil.domain.model.stream
import io.github.tiper.vigil.domain.usecase.CameraSpeakerUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Talking through the camera's speaker: a clip recorded while held down, sent when let go.
 *
 * @param cameras the camera on screen, as it changes.
 * @param shown the camera on screen now.
 */
class ViewerTalk internal constructor(
    private val scope: CoroutineScope,
    private val useCase: CameraSpeakerUseCase,
    cameras: Flow<Camera>,
    private val messages: SendChannel<ViewerMessage>,
    private val shown: () -> Camera?,
) {
    /**
     * The camera's speaker, once it's been found. Asked once per camera, by the first to want it:
     * the button comes and goes with the controls, and the camera needn't hear about that.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val speaker: StateFlow<CameraSpeaker?> = cameras
        .distinctUntilChanged { a, b -> a.stream == b.stream && a.onvif == b.onvif }
        .mapLatest { camera -> catching { useCase.find(camera) }.getOrNull() }
        .stateIn(scope, SharingStarted.Lazily, null)

    private val _speaking = MutableStateFlow(false)

    /** The user is recording a clip: the camera's sound stays off, or the clip would pick it up. */
    val speaking: StateFlow<Boolean> = _speaking.asStateFlow()

    fun setSpeaking(on: Boolean) {
        _speaking.value = on
    }

    private val _sending = MutableStateFlow(false)

    /** A clip is on its way to the camera, which takes as long as the clip on some. */
    val sending: StateFlow<Boolean> = _sending.asStateFlow()

    /** Plays [clip] on the camera's speaker. */
    fun send(clip: ByteArray) {
        val camera = shown() ?: return
        val speaker = speaker.value ?: return
        if (clip.size < SHORTEST_CLIP_BYTES) {
            messages.trySend(ViewerMessage.HoldToTalk)
            return
        }
        _sending.value = true
        scope.launch {
            try {
                catching { useCase.play(camera, speaker, clip) }.onFailure { messages.send(ViewerMessage.SpeakerFailed) }
            } finally {
                _sending.value = false
            }
        }
    }

    fun microphoneRefused() {
        messages.trySend(ViewerMessage.MicrophoneRefused)
    }

    fun microphoneFailed() {
        messages.trySend(ViewerMessage.MicrophoneFailed)
    }
}

/** A quarter of a second, of 8 kHz 16-bit sound. */
private const val SHORTEST_CLIP_BYTES = 4_000
