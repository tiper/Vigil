package io.github.tiper.vigil.domain.repository

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import kotlinx.coroutines.flow.Flow

interface CameraRepository {
    fun observeCameras(): Flow<List<Camera>>

    fun observeCamera(id: CameraId): Flow<Camera?>

    suspend fun save(camera: Camera)

    /**
     * Saves [cameras] in one go, as [save] would one by one. This default stops at the first that
     * fails and keeps those before it; the repository that stores them overrides it to save all or none.
     */
    suspend fun saveAll(cameras: List<Camera>) = cameras.forEach { save(it) }

    suspend fun delete(id: CameraId)

    /** Persists a new display order. Cameras missing from [ids] keep their relative order at the end. */
    suspend fun reorder(ids: List<CameraId>)
}
