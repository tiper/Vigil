package io.github.tiper.vigil.domain.repository

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraSpeaker

interface CameraSpeakerRepository {
    /** How to play sound out of [camera], or `null` if it can't, or Vigil can't tell. */
    suspend fun find(camera: Camera): CameraSpeaker?

    /** Plays [clip], [io.github.tiper.vigil.domain.model.SPEAKER_CLIP] sound, on [speaker]. */
    suspend fun play(camera: Camera, speaker: CameraSpeaker, clip: ByteArray)
}
