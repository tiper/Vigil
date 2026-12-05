package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.repository.CameraRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Turns a camera's picture a quarter clockwise wherever it's shown, recorded or synced, as its editor does.
 * Each turn starts from what was saved, and turns wait for each other, so quick presses all count.
 */
@Inject
class RotateCameraUseCase(private val repository: CameraRepository) {
    private val turning = Mutex()

    suspend operator fun invoke(id: CameraId): Unit = turning.withLock {
        val camera = repository.observeCamera(id).first() ?: return
        repository.save(camera.copy(orientation = camera.orientation.copy(rotation = camera.orientation.rotation.clockwise)))
    }
}
