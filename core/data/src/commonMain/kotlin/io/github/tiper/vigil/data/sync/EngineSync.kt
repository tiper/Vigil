package io.github.tiper.vigil.data.sync

import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.PairingResult
import io.github.tiper.vigil.domain.model.SyncPeer
import io.github.tiper.vigil.domain.model.SyncState
import io.github.tiper.vigil.domain.repository.SyncRepository
import io.github.tiper.vigil.sync.PairResult
import io.github.tiper.vigil.sync.PairingCode
import io.github.tiper.vigil.sync.SyncDevice
import io.github.tiper.vigil.sync.SyncEngine
import io.github.tiper.vigil.sync.SyncStatus
import io.github.tiper.vigil.sync.SyncStore
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch

/** Sync where the app has sockets of its own: it runs the [SyncEngine] itself. */
internal class EngineSync(
    private val platform: SyncPlatform,
    private val store: SyncStore,
    private val local: SyncLocalDataSource,
) : SyncRepository {
    private val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> println("Vigil sync stopped: $error") },
    )
    private val engine = MutableStateFlow<SyncEngine?>(null)
    private val name = MutableStateFlow<String?>(null)
    private val running = MutableStateFlow(false)

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeState(): Flow<SyncState> =
        combine(engine.flatMapLatest { it?.status ?: flowOf(SyncStatus()) }, name.filterNotNull()) { status, name ->
            SyncState(
                available = true,
                deviceName = name,
                paired = status.paired,
                connected = status.connected.map { SyncPeer(it.id, it.name) },
                waiting = status.waiting.map { SyncPeer(it.device.id, it.device.name) },
                nearby = status.nearby.map { SyncPeer(it.device.id, it.device.name) },
                seen = status.seen.map { SyncPeer(it.device.id, it.device.name) },
                pairingCode = status.code?.text,
            )
        }.onStart { run() }

    override fun start() {
        scope.launch { if (local.group() != null) run() }
    }

    /**
     * Puts this device on the network: announcing it, looking for others and, on iOS, asking for
     * the permission that takes. A device that isn't paired only does that for the Sync screen.
     */
    private fun run() {
        if (!running.compareAndSet(expect = false, update = true)) return
        scope.launch {
            val identity = local.identity()
            name.value = identity.name ?: platform.deviceName
            // Other devices see the name in this one's advert, so a new name means a fresh engine.
            name.filterNotNull().collectLatest { name ->
                val engine = SyncEngine(SyncDevice(identity.id, name), platform.network, platform.discovery, store, local, platform.random)
                this@EngineSync.engine.value = engine
                // Sync is a background nicety: when the network fails it, it tries again.
                while (true) {
                    catching { engine.run() }
                    delay(RESTART)
                }
            }
        }
    }

    override suspend fun waitForPairing() = engine().startPairing()

    override suspend fun stopWaiting() = engine().stopPairing()

    override suspend fun pair(peerId: String, code: String): PairingResult {
        val pairingCode = PairingCode.parse(code) ?: return PairingResult.InvalidCode
        val engine = engine()
        val peer = engine.status.value.waiting.firstOrNull { it.device.id == peerId } ?: return PairingResult.Unreachable
        return when (engine.pair(peer, pairingCode)) {
            PairResult.Paired -> PairingResult.Paired
            PairResult.WrongCode -> PairingResult.WrongCode
            PairResult.Unreachable -> PairingResult.Unreachable
        }
    }

    override suspend fun leave() = engine().leave()

    override suspend fun rename(name: String) {
        if (name.isBlank()) return
        local.rename(name)
        this.name.value = name
    }

    private suspend fun engine(): SyncEngine {
        run()
        return engine.filterNotNull().first()
    }
}

private val RESTART = 30.seconds
