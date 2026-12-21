package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.Composable
import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.ui.window.LocalCovered
import kotlinx.coroutines.flow.Flow

/**
 * Plays [audio] while in the composition. Live sound: a chunk that would play more than
 * [MAX_LATENCY_MS] late is dropped rather than queued. Silent while [LocalCovered]: the app lock keeps
 * the screens behind it composed, and nothing it hides may be heard.
 */
@Composable
fun AudioPlayer(audio: Flow<AudioChunk>) {
    if (!LocalCovered.current) PlatformAudioPlayer(audio)
}

@Composable
internal expect fun PlatformAudioPlayer(audio: Flow<AudioChunk>)

internal const val MAX_LATENCY_MS = 400
