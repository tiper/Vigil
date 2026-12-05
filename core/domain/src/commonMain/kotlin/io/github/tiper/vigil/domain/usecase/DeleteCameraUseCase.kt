package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.repository.CameraRepository

@Inject
class DeleteCameraUseCase(private val repository: CameraRepository) {
    suspend operator fun invoke(id: CameraId) = repository.delete(id)
}
