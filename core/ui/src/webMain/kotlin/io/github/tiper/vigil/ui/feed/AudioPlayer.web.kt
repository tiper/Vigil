package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.Composable
import io.github.tiper.vigil.domain.model.AudioChunk
import kotlinx.coroutines.flow.Flow

/** RTSP reaches this platform through a player (the relay), so no sound arrives here. */
@Composable
internal actual fun PlatformAudioPlayer(audio: Flow<AudioChunk>) = Unit
