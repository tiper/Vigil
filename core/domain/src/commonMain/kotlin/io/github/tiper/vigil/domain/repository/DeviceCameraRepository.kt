package io.github.tiper.vigil.domain.repository

import io.github.tiper.vigil.domain.model.DeviceCameraSettings
import io.github.tiper.vigil.domain.model.DeviceCameraStatus
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** This device as a camera: what the user chose, which is kept, and how it's going, which isn't. */
interface DeviceCameraRepository {
    /** The settings, with a password and a camera id made up the first time they're read. */
    fun observeSettings(): Flow<DeviceCameraSettings>

    suspend fun update(transform: (DeviceCameraSettings) -> DeviceCameraSettings)

    /** A new random password for the stream. */
    suspend fun newPassword()

    val status: StateFlow<DeviceCameraStatus>

    /** Told by whatever runs the camera on this platform. */
    fun report(status: DeviceCameraStatus)
}
