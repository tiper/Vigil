package io.github.tiper.vigil.data.sync

import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.domain.model.PairingResult
import io.github.tiper.vigil.domain.model.SyncState
import io.github.tiper.vigil.domain.repository.SyncRepository
import io.github.tiper.vigil.sync.SecureRandom
import io.github.tiper.vigil.sync.SyncDiscovery
import io.github.tiper.vigil.sync.SyncNetwork
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.flowOf

/** What sync needs from the platform. */
internal class SyncPlatform(
    val network: SyncNetwork,
    val discovery: SyncDiscovery,
    val random: SecureRandom,
    /** What to call this device until someone renames it. */
    val deviceName: String,
)

/** `null` where the app can't sync: a browser has no sockets. */
internal expect fun syncPlatform(context: PlatformContext, dispatcher: CoroutineDispatcher): SyncPlatform?

/** A browser: nothing to sync with. */
internal object UnavailableSync : SyncRepository {
    override fun observeState() = flowOf(SyncState())

    override fun start() = Unit

    override suspend fun waitForPairing() = Unit

    override suspend fun stopWaiting() = Unit

    override suspend fun pair(peerId: String, code: String) = PairingResult.Unreachable

    override suspend fun leave() = Unit

    override suspend fun rename(name: String) = Unit
}
