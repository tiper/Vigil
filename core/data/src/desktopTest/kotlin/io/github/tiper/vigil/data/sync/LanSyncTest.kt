package io.github.tiper.vigil.data.sync

import io.github.tiper.vigil.sync.MdnsDiscovery
import io.github.tiper.vigil.sync.MdnsSocket
import io.github.tiper.vigil.sync.PairResult
import io.github.tiper.vigil.sync.PairingCode
import io.github.tiper.vigil.sync.SyncDevice
import io.github.tiper.vigil.sync.SyncEngine
import io.github.tiper.vigil.sync.SyncGroup
import io.github.tiper.vigil.sync.SyncRecord
import io.github.tiper.vigil.sync.SyncRecords
import io.github.tiper.vigil.sync.SyncSettings
import io.github.tiper.vigil.sync.SyncStore
import java.net.InetAddress
import java.net.NetworkInterface
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * Two engines on this machine, over real sockets and real multicast DNS, all on loopback: their sync servers listen there
 * and their adverts go out there, so the test needs no network and nothing on one sees it.
 */
class LanSyncTest {
    @Test
    fun pairsAndSyncsOverTheNetwork(): Unit = runBlocking {
        // Not yet tried on CI's Linux, whose loopback isn't flagged for multicast.
        if (System.getenv("CI") != null) return@runBlocking
        val desktop = Device("aaaa-desktop")
        val tv = Device("bbbb-tv")
        val jobs = listOf(launch { desktop.engine.run() }, launch { tv.engine.run() })
        try {
            withTimeout(30.seconds) {
                desktop.store.put("camera/1", "Hall")
                tv.engine.startPairing()
                val waiting = desktop.engine.status.first { status -> status.waiting.any { it.device.id == tv.id } }
                    .waiting.first { it.device.id == tv.id }
                assertEquals(LOOPBACK, waiting.host)
                assertEquals(PairResult.Paired, desktop.engine.pair(waiting, tv.engine.status.value.code!!))
                tv.store.records.first { it["camera/1"]?.value == "Hall" }
                tv.store.put("camera/1", "Front door")
                desktop.store.records.first { it["camera/1"]?.value == "Front door" }
            }
        } finally {
            jobs.forEach { it.cancel() }
        }
    }

    private class Device(val id: String) {
        val store = Store(id)
        private var group: SyncGroup? = null
        val engine = SyncEngine(
            me = SyncDevice(id, id),
            network = KtorSyncNetwork(Dispatchers.IO, LOOPBACK),
            // Adverts go out on loopback, and name only the address the server listens on, whatever else loopback has.
            discovery = MdnsDiscovery(object : MdnsSocket by JvmMdnsSocket({ listOf(NetworkInterface.getByInetAddress(InetAddress.getByName(LOOPBACK))) }) {
                override fun addresses() = listOf(LOOPBACK)
            }),
            store = store,
            settings = object : SyncSettings {
                override suspend fun group() = group

                override suspend fun setGroup(group: SyncGroup?) {
                    this@Device.group = group
                }
            },
            random = secureRandom,
        )
    }

    private companion object {
        /** IPv4, as adverts carry only IPv4 addresses. */
        const val LOOPBACK = "127.0.0.1"
    }

    private class Store(private val device: String) : SyncStore {
        override val records = MutableStateFlow<Map<String, SyncRecord>>(emptyMap())

        fun put(key: String, value: String?) = records.update {
            it + (key to SyncRecord(key, SyncRecords.stamp(System.currentTimeMillis(), it.values.map(SyncRecord::updatedAt)), device, value))
        }

        override suspend fun apply(records: List<SyncRecord>) =
            this.records.update { held -> held + SyncRecords.newer(held, records).associateBy { it.key } }
    }
}

/**
 * Pairs with a real app showing VIGIL_PAIR_CODE, sends it a camera and prints what comes back.
 * For trying sync against the iOS simulator or a phone by hand.
 */
class PairWithAppTest {
    @Test
    fun pairWithApp(): Unit = runBlocking {
        val code = System.getenv("VIGIL_PAIR_CODE") ?: return@runBlocking
        val store = object : SyncStore {
            override val records = MutableStateFlow(
                mapOf(
                    "camera/5e0d7c31-9a26-4b8f-8d14-c7f3a1e90b62" to SyncRecord(
                        "camera/5e0d7c31-9a26-4b8f-8d14-c7f3a1e90b62",
                        System.currentTimeMillis(),
                        "desktop-test",
                        """{"id":"5e0d7c31-9a26-4b8f-8d14-c7f3a1e90b62","name":"From desktop","protocol":"mjpeg","url":"http://127.0.0.1:8081/video.mjpg"}""",
                    ),
                ),
            )

            override suspend fun apply(records: List<SyncRecord>) =
                this.records.update { held -> held + SyncRecords.newer(held, records).associateBy { it.key } }
        }
        var group: SyncGroup? = null
        val settings = object : SyncSettings {
            override suspend fun group() = group

            override suspend fun setGroup(new: SyncGroup?) {
                group = new
            }
        }
        val engine = SyncEngine(
            SyncDevice("0000-desktop-test", "Desktop test"),
            KtorSyncNetwork(Dispatchers.IO),
            MdnsDiscovery(JvmMdnsSocket()),
            store,
            settings,
            secureRandom,
        )
        val job = launch(Dispatchers.IO) { engine.run() }
        try {
            withTimeout(60.seconds) {
                val waiting = engine.status.first { it.waiting.isNotEmpty() }.waiting.first()
                println("Pairing with ${waiting.device.name} at ${waiting.host}:${waiting.advert.port}")
                println("Result: ${engine.pair(waiting, PairingCode.parse(code)!!)}")
                val connected = engine.status.first { it.connected.isNotEmpty() }
                println("Connected: ${connected.connected}")
                delay(5.seconds)
                store.records.value.values.forEach { println("Record ${it.key} ${it.value?.take(80)}") }
            }
        } finally {
            job.cancel()
        }
    }
}
