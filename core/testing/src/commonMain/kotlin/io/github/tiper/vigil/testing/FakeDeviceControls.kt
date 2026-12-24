package io.github.tiper.vigil.testing

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraControls
import io.github.tiper.vigil.domain.model.CameraSpeaker
import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import io.github.tiper.vigil.domain.model.LightLevel
import io.github.tiper.vigil.domain.repository.CameraControlsRepository
import io.github.tiper.vigil.domain.repository.CameraSpeakerRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first

/** A phone camera with a light and two lenses, which turns down whatever [failing] is set to. */
class FakeControls : CameraControlsRepository {
    var current = CameraControls(light = false, lens = DeviceCameraLens.Back)
    var failing = false
    var asked = 0

    override suspend fun controls(camera: Camera): CameraControls {
        asked++
        return current
    }

    override suspend fun setLight(camera: Camera, on: Boolean) {
        if (failing) error("Refused")
        current = current.copy(light = on)
    }

    override suspend fun setLightLevel(camera: Camera, level: LightLevel) {
        if (failing) error("Refused")
        current = current.copy(lightLevel = level)
    }

    override suspend fun setLens(camera: Camera, lens: DeviceCameraLens) {
        if (failing) error("Refused")
        // The front lens has no light by it.
        current = current.copy(lens = lens, light = if (lens == DeviceCameraLens.Front) null else false)
    }

    override suspend fun setMode(camera: Camera, mode: DeviceCameraMode) {
        if (failing) error("Refused")
        current = current.copy(mode = mode)
    }
}

/** A speaker on every camera, at its address, keeping what it [played]; playing fails while [failing]. */
class FakeSpeaker : CameraSpeakerRepository {
    var failing = false
    val played = mutableListOf<ByteArray>()

    /** The camera each clip was sent as, and the speaker it was sent to. */
    val playedOn = mutableListOf<Pair<Camera, CameraSpeaker>>()

    /** Cameras take their time to answer while `false`. */
    val answering = MutableStateFlow(true)
    var asked = 0

    override suspend fun find(camera: Camera): CameraSpeaker? {
        asked++
        answering.first { it }
        return CameraSpeaker.Backchannel(camera.source.url)
    }

    override suspend fun play(camera: Camera, speaker: CameraSpeaker, clip: ByteArray) {
        if (failing) error("Refused")
        played += clip
        playedOn += camera to speaker
    }
}
