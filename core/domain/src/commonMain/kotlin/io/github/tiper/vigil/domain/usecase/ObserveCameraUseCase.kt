package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.repository.CameraRepository
import kotlinx.coroutines.flow.Flow

@Inject
class ObserveCameraUseCase(private val repository: CameraRepository) {
    operator fun invoke(id: CameraId): Flow<Camera?> = repository.observeCamera(id)
}
