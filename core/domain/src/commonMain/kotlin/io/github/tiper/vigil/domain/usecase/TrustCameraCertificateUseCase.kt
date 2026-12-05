package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.repository.CameraRepository
import kotlinx.coroutines.flow.first

/** Remembers the certificate the user accepted for a camera, which syncs along with it. */
@Inject
class TrustCameraCertificateUseCase(private val repository: CameraRepository) {
    suspend operator fun invoke(id: CameraId, certificate: String) {
        repository.observeCamera(id).first()?.let { repository.save(it.copy(certificate = certificate)) }
    }
}
