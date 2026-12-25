package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** Records clips for a camera's speaker, as [io.github.tiper.vigil.domain.model.SPEAKER_CLIP] sound. */
interface Microphone {
    /** Whether the user has let Vigil use it. */
    val isAllowed: Boolean

    /** Asks the user for it; the answer shows in [isAllowed]. [onRefused] when it was refused for good: the system won't ask again. */
    fun request(onRefused: () -> Unit)

    /** Where the user can allow it after all. */
    fun openSettings()

    /** Starts recording; `false` if it can't. Past [io.github.tiper.vigil.domain.model.MAX_SPEAKER_CLIP_BYTES] the rest is left out. */
    fun start(): Boolean

    /** Each time the system takes it away, for a call say: nothing more is recorded. Never where the system doesn't tell. */
    val interruptions: Flow<Unit> get() = emptyFlow()

    /** Stops, and gives what was recorded; `null` if it never got going. */
    fun stop(): ByteArray?
}

/** The device's microphone; `null` where Vigil can't record, or play a clip on a camera if it did. */
@Composable
expect fun rememberMicrophone(): Microphone?
