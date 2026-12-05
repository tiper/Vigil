package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.repository.CameraRepository
import kotlinx.coroutines.flow.Flow

@Inject
class ObserveCamerasUseCase(private val repository: CameraRepository) {
    operator fun invoke(): Flow<List<Camera>> = repository.observeCameras()
}
