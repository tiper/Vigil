package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.Composable

/** Records clips for a camera's speaker, as [io.github.tiper.vigil.domain.model.SPEAKER_CLIP] sound. */
interface Microphone {
    /** Whether the user has let Vigil use it. */
    val isAllowed: Boolean

    /** Asks the user for it, or sends them to the system's settings once it won't ask again; the answer shows in [isAllowed]. */
    fun request()

    /** Starts recording; `false` if it can't. Past [io.github.tiper.vigil.domain.model.MAX_SPEAKER_CLIP_BYTES] the rest is left out. */
    fun start(): Boolean

    /** Stops, and gives what was recorded; `null` if it never got going. */
    fun stop(): ByteArray?
}

/** The device's microphone; `null` where Vigil can't record, or play a clip on a camera if it did. */
@Composable
expect fun rememberMicrophone(): Microphone?
