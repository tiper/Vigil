package io.github.tiper.vigil.domain.repository

import io.github.tiper.vigil.domain.model.PairingResult
import io.github.tiper.vigil.domain.model.SyncState
import kotlinx.coroutines.flow.Flow

/** Keeps the cameras the same on every paired device on the local network. */
interface SyncRepository {
    /** Where sync stands. Watching it starts sync, paired or not, since pairing needs it running. */
    fun observeState(): Flow<SyncState>

    /** Starts syncing in the background if this device is paired; calling it again does nothing. */
    fun start()

    /** Shows a code and waits for another device to pair this one. */
    suspend fun waitForPairing()

    suspend fun stopWaiting()

    /** Pairs [peerId], a device waiting to be paired, using the [code] it shows. */
    suspend fun pair(peerId: String, code: String): PairingResult

    /** Stops syncing; the cameras stay. */
    suspend fun leave()

    suspend fun rename(name: String)
}
