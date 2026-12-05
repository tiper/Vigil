package io.github.tiper.vigil.testing

import io.github.tiper.vigil.domain.model.PairingResult
import io.github.tiper.vigil.domain.model.SyncState
import io.github.tiper.vigil.domain.repository.SyncRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** Sync whose pairing answers with whatever [answer] is completed with, and whose writes fail while [failing]. */
class FakeSync : SyncRepository {
    val state = MutableStateFlow(SyncState(available = true))
    val answer = CompletableDeferred<PairingResult>()
    var failing = false

    override fun observeState(): Flow<SyncState> = state
    override fun start() = Unit
    override suspend fun waitForPairing() = write()
    override suspend fun stopWaiting() = write()
    override suspend fun pair(peerId: String, code: String): PairingResult = write().let { answer.await() }
    override suspend fun leave() = write()
    override suspend fun rename(name: String) = write()

    private fun write() {
        if (failing) error("Disk full")
    }
}
