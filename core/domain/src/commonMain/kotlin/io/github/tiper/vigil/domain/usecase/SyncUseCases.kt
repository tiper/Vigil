package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.PairingResult
import io.github.tiper.vigil.domain.model.SyncState
import io.github.tiper.vigil.domain.repository.SyncRepository
import kotlinx.coroutines.flow.Flow

@Inject
class ObserveSyncStateUseCase(private val repository: SyncRepository) {
    operator fun invoke(): Flow<SyncState> = repository.observeState()
}

@Inject
class WaitForPairingUseCase(private val repository: SyncRepository) {
    suspend operator fun invoke() = repository.waitForPairing()
}

@Inject
class StopWaitingForPairingUseCase(private val repository: SyncRepository) {
    suspend operator fun invoke() = repository.stopWaiting()
}

@Inject
class PairDeviceUseCase(private val repository: SyncRepository) {
    suspend operator fun invoke(peerId: String, code: String): PairingResult = repository.pair(peerId, code)
}

@Inject
class LeaveSyncUseCase(private val repository: SyncRepository) {
    suspend operator fun invoke() = repository.leave()
}

@Inject
class RenameDeviceUseCase(private val repository: SyncRepository) {
    suspend operator fun invoke(name: String) = repository.rename(name.trim())
}
