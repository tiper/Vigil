package io.github.tiper.vigil.domain.repository

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraControls
import io.github.tiper.vigil.domain.model.DeviceCameraLens
import io.github.tiper.vigil.domain.model.DeviceCameraMode
import io.github.tiper.vigil.domain.model.LightLevel

/** What a viewer can change on cameras that let Vigil: phones being Vigil cameras. */
interface CameraControlsRepository {
    /** What [camera] lets Vigil change, and how it is now; nothing for most cameras, or when Vigil can't tell. */
    suspend fun controls(camera: Camera): CameraControls

    /** Turns [camera]'s light [on] or off. It goes off by itself once nobody is watching. */
    suspend fun setLight(camera: Camera, on: Boolean)

    /** Sets how bright [camera]'s light shines, for one that said it can be dimmed. */
    suspend fun setLightLevel(camera: Camera, level: LightLevel)

    /** Streams from [camera]'s [lens], which it keeps to. */
    suspend fun setLens(camera: Camera, lens: DeviceCameraLens)

    /** Has [camera] stream in [mode], one of those it offers. */
    suspend fun setMode(camera: Camera, mode: DeviceCameraMode)
}
