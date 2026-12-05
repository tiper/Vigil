package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.repository.CameraBackupRepository

@Inject
class ExportCamerasUseCase(private val repository: CameraBackupRepository) {
    suspend operator fun invoke(): String = repository.export()
}

@Inject
class ImportCamerasUseCase(private val repository: CameraBackupRepository) {
    /** @return how many cameras were imported. */
    suspend operator fun invoke(backup: String): Int = repository.import(backup)
}
