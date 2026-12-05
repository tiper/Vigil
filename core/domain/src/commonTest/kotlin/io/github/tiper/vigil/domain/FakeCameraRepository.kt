package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.repository.CameraRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

class FakeCameraRepository : CameraRepository {
    val cameras = MutableStateFlow<List<Camera>>(emptyList())

    override fun observeCameras(): Flow<List<Camera>> = cameras

    override fun observeCamera(id: CameraId): Flow<Camera?> =
        cameras.map { list -> list.firstOrNull { it.id == id } }

    override suspend fun save(camera: Camera) =
        cameras.update { list -> list.filterNot { it.id == camera.id } + camera }

    override suspend fun delete(id: CameraId) =
        cameras.update { list -> list.filterNot { it.id == id } }

    override suspend fun reorder(ids: List<CameraId>) = cameras.update { list ->
        val byId = list.associateBy { it.id }
        ids.mapNotNull { byId[it] } + list.filterNot { it.id in ids }
    }
}
