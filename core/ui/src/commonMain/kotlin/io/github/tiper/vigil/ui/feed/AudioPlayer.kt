package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.Composable
import io.github.tiper.vigil.domain.model.AudioChunk
import kotlinx.coroutines.flow.Flow

/**
 * Plays [audio] while in the composition. Live sound: a chunk that would play more than
 * [MAX_LATENCY_MS] late is dropped rather than queued.
 */
@Composable
expect fun AudioPlayer(audio: Flow<AudioChunk>)

internal const val MAX_LATENCY_MS = 400
