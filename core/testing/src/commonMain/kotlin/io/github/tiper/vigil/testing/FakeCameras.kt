package io.github.tiper.vigil.testing

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.ViewSettings
import io.github.tiper.vigil.domain.repository.CameraRepository
import io.github.tiper.vigil.domain.repository.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

/** A plain MJPEG camera named and addressed after [id]. */
fun camera(id: String) = Camera(CameraId(id), id, StreamSource.Mjpeg("http://$id"))

/** Cameras kept in memory; changing them throws while [failing]. */
class FakeCameras(vararg cameras: Camera) : CameraRepository {
    val cameras = MutableStateFlow(cameras.toList())
    var failing = false

    override fun observeCameras(): Flow<List<Camera>> = cameras
    override fun observeCamera(id: CameraId): Flow<Camera?> = cameras.map { list -> list.firstOrNull { it.id == id } }

    override suspend fun save(camera: Camera) {
        if (failing) error("Disk full")
        cameras.update { list -> list.filterNot { it.id == camera.id } + camera }
    }

    override suspend fun delete(id: CameraId) {
        if (failing) error("Disk full")
        cameras.update { list -> list.filterNot { it.id == id } }
    }

    override suspend fun reorder(ids: List<CameraId>) {
        if (failing) error("Disk full")
        cameras.update { list -> ids.distinct().mapNotNull { id -> list.firstOrNull { it.id == id } } + list.filterNot { it.id in ids } }
    }
}

/** View settings kept in memory; changing them throws while [failing]. */
class FakeSettings : SettingsRepository {
    val state = MutableStateFlow(ViewSettings())
    var failing = false

    override fun observeViewSettings(): Flow<ViewSettings> = state

    override suspend fun updateViewSettings(transform: (ViewSettings) -> ViewSettings) {
        if (failing) error("Disk full")
        state.update(transform)
    }
}
