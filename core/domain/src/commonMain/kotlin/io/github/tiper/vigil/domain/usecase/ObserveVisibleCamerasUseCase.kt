package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.lock.AppLock
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.repository.CameraRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The cameras for what shows them outside the app, where its lock can't be opened: widgets, the
 * launcher's shortcuts and the car. `null` while the lock is on, when even their names stay private.
 */
@Inject
class ObserveVisibleCamerasUseCase(private val cameras: CameraRepository, private val lock: AppLock) {
    operator fun invoke(): Flow<List<Camera>?> =
        combine(cameras.observeCameras(), lock.isEnabled) { cameras, locked -> cameras.takeUnless { locked } }.distinctUntilChanged()
}
