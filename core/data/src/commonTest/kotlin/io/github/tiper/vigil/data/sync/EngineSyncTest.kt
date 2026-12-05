package io.github.tiper.vigil.data.sync

import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.data.platform.PlainSecretStore
import io.github.tiper.vigil.domain.repository.SyncRepository
import io.github.tiper.vigil.sync.SecureRandom
import io.github.tiper.vigil.sync.SyncAdvert
import io.github.tiper.vigil.sync.SyncChannel
import io.github.tiper.vigil.sync.SyncDiscovery
import io.github.tiper.vigil.sync.SyncGroup
import io.github.tiper.vigil.sync.SyncNetwork
import io.github.tiper.vigil.sync.SyncRecord
import io.github.tiper.vigil.sync.SyncService
import io.github.tiper.vigil.sync.SyncStore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json

class EngineSyncTest {
    private class Files : KeyValueStore {
        private val files = HashMap<String, String>()

        override suspend fun read(key: String) = files[key]

        override suspend fun write(key: String, value: String) {
            files[key] = value
        }

        override suspend fun delete(key: String) {
            files -= key
        }
    }

    private val advertising = MutableStateFlow(false)
    private val discovery = object : SyncDiscovery {
        override suspend fun advertise(adverts: Flow<SyncAdvert>) {
            advertising.value = true
            awaitCancellation()
        }

        override fun browse(): Flow<List<SyncService>> = emptyFlow()
    }
    private val network = object : SyncNetwork {
        override suspend fun listen(scope: CoroutineScope, onConnection: suspend (SyncChannel) -> Unit) = 1234

        override suspend fun connect(host: String, port: Int): SyncChannel = error("No one to connect to")
    }
    private val store = object : SyncStore {
        override val records: Flow<Map<String, SyncRecord>> = emptyFlow()

        override suspend fun apply(records: List<SyncRecord>) = Unit
    }
    private val files = Files()
    private val local = SyncLocalDataSource(files, PlainSecretStore(files), Json, Dispatchers.Default)
    private val sync: SyncRepository = EngineSync(SyncPlatform(network, discovery, SecureRandom { ByteArray(it) }, "Phone"), store, local)

    /** Real time: the engine runs on a scope of its own. */
    private fun test(block: suspend () -> Unit) = runTest { withContext(Dispatchers.Default) { withTimeout(5.seconds) { block() } } }

    @Test
    fun anUnpairedDeviceStaysOffTheNetwork() = test {
        sync.start()

        delay(200.milliseconds)
        assertFalse(advertising.value)
    }

    @Test
    fun aPairedDeviceSyncsFromLaunch() = test {
        local.setGroup(SyncGroup(ByteArray(SyncGroup.KEY_SIZE)))

        sync.start()

        advertising.first { it }
    }

    @Test
    fun theSyncScreenAloneBringsItUp() = test {
        sync.start()

        assertEquals("Phone", sync.observeState().first().deviceName)
        advertising.first { it }
    }

    @Test
    fun pairingWorksWithoutLaunchHavingStartedIt() = test {
        sync.start()

        sync.waitForPairing()

        sync.observeState().first { it.pairingCode != null }
    }
}
