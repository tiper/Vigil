package io.github.tiper.vigil.sync

import kotlin.io.encoding.Base64
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class SyncEngineTest {
    @Test
    fun pairedDevicesShareTheirCameras() = runTest {
        val lan = Lan()
        val desktop = lan.device("a-desktop", this)
        val tv = lan.device("b-tv", this)
        desktop.store.put("camera/1", "Hall")
        tv.store.put("camera/2", "Garden")

        tv.engine.startPairing()
        val waiting = desktop.engine.status.first { it.waiting.isNotEmpty() }.waiting.single()
        assertEquals("b-tv", waiting.device.name)
        val code = tv.engine.status.value.code!!
        assertEquals(PairResult.Paired, desktop.engine.pair(waiting, code))

        // Each gets the other's camera.
        tv.store.records.first { it["camera/1"]?.value == "Hall" }
        desktop.store.records.first { it["camera/2"]?.value == "Garden" }
        assertNull(tv.engine.status.value.code)

        // A change on either side goes across, removals too.
        tv.store.put("camera/1", "Front door")
        desktop.store.records.first { it["camera/1"]?.value == "Front door" }
        desktop.store.put("camera/2", null)
        tv.store.records.first { it["camera/2"]?.removed == true }
        assertEquals(listOf("b-tv"), desktop.engine.status.value.connected.map { it.name })
    }

    @Test
    fun afterTheFirstExchangeOnlyChangesGoAcrossAndNothingComesBack() = runTest {
        val lan = Lan()
        val group = SyncGroup.create(lan.random)
        val desktop = lan.device("a-desktop", this, group)
        val tv = lan.device("b-tv", this, group)
        desktop.store.put("camera/1", "Hall")
        desktop.store.put("camera/2", "Garden")
        desktop.store.put("camera/3", "Garage")
        tv.store.records.first { it.size == 3 }
        runCurrent()
        val tvHeard = tv.store.received.size
        val desktopHeard = desktop.store.received.size

        desktop.store.put("camera/1", "Front door")
        tv.store.records.first { it["camera/1"]?.value == "Front door" }
        runCurrent()

        assertEquals(listOf(listOf("camera/1")), tv.store.received.drop(tvHeard).map { records -> records.map { it.key } })
        assertEquals(desktopHeard, desktop.store.received.size)
    }

    @Test
    fun anOlderDeviceThatSendsEverythingGetsEveryChange() = runTest {
        val lan = Lan()
        val group = SyncGroup.create(lan.random)
        val desktop = lan.device("b-desktop", this, group)
        desktop.store.put("camera/1", "Hall")
        runCurrent()

        // An older version: everything it holds on every change, what it was just sent included.
        val old = Store("a-old")
        old.put("camera/2", "Garden")
        val channel = lan.network.connect("lan", 1)
        channel.write(byteArrayOf(SyncMessage.SYNC) + group.seal(SyncMessage.encode(SyncMessage.Hello("a-old", "Old")), lan.random))
        assertIs<SyncMessage.Hello>(channel.read()?.let(group::open)?.let(SyncMessage::decode))
        backgroundScope.launch {
            old.records.collect { channel.write(group.seal(SyncMessage.encode(SyncMessage.State(it.values.toList())), lan.random)) }
        }
        backgroundScope.launch {
            while (true) {
                val message = channel.read()?.let(group::open)?.let(SyncMessage::decode) ?: break
                if (message is SyncMessage.State && message.records.isNotEmpty()) old.apply(message.records)
            }
        }

        desktop.store.records.first { it["camera/2"]?.value == "Garden" }
        old.records.first { it["camera/1"]?.value == "Hall" }
        desktop.store.put("camera/1", "Front door")
        desktop.store.put("camera/3", "Garage")
        old.records.first { it["camera/1"]?.value == "Front door" && it["camera/3"]?.value == "Garage" }
        old.put("camera/2", null)
        desktop.store.records.first { it["camera/2"]?.removed == true }
        runCurrent()
        assertEquals(old.records.value, desktop.store.records.value)
    }

    @Test
    fun aReconnectionGetsEverythingAgain() = runTest {
        val lan = Lan()
        val group = SyncGroup.create(lan.random)
        val desktop = lan.device("b-desktop", this, group)
        desktop.store.put("camera/1", "Hall")
        desktop.store.put("camera/2", "Garden")
        runCurrent()

        val first = lan.join(group, "a-phone")
        assertEquals(setOf("camera/1", "camera/2"), first.nextState(group)?.map { it.key }?.toSet())
        first.close()
        desktop.engine.status.first { it.connected.isEmpty() }

        // What the last connection was sent may never have arrived: the next one starts afresh.
        val second = lan.join(group, "a-phone")
        assertEquals(setOf("camera/1", "camera/2"), second.nextState(group)?.map { it.key }?.toSet())
    }

    @Test
    fun aNewerConnectionReplacesTheOldOneAndGetsEverything() = runTest {
        val lan = Lan()
        val group = SyncGroup.create(lan.random)
        val desktop = lan.device("b-desktop", this, group)
        desktop.store.put("camera/1", "Hall")
        runCurrent()

        val old = lan.join(group, "a-phone")
        assertEquals(listOf("camera/1"), old.nextState(group)?.map { it.key })
        desktop.store.put("camera/2", "Garden")
        // The old connection may be dead, with this change sent into it or not.
        val new = lan.join(group, "a-phone")

        assertEquals(setOf("camera/1", "camera/2"), new.nextState(group)?.map { it.key }?.toSet())
        while (old.nextState(group) != null) Unit // ends once the old session is closed
        desktop.store.put("camera/3", "Garage")
        assertEquals(listOf("camera/3"), new.nextState(group)?.map { it.key })
        assertEquals(listOf("a-phone"), desktop.engine.status.value.connected.map { it.id })
    }

    @Test
    fun aRecordTheStoreRefusesEndsTheSession() = runTest {
        val lan = Lan()
        val group = SyncGroup.create(lan.random)
        val desktop = lan.device("b-desktop", this, group)
        desktop.store.put("camera/1", "Hall")
        runCurrent()
        desktop.store.refuse = true

        val channel = lan.join(group, "a-phone")
        channel.nextState(group)
        desktop.engine.status.first { it.connected.isNotEmpty() }
        channel.write(group.seal(SyncMessage.encode(SyncMessage.State(listOf(SyncRecord("camera/2", 5, "a-phone", "Garden")))), lan.random))

        // Better to start again than carry on as if it had been taken.
        assertNull(channel.nextState(group))
        desktop.engine.status.first { it.connected.isEmpty() }
        assertNull(desktop.store.records.value["camera/2"])
    }

    @Test
    fun aNewDeviceJoinsTheGroupOfTheOneShowingTheCode() = runTest {
        val lan = Lan()
        val group = SyncGroup.create(lan.random)
        val camera = lan.device("a-camera", this, group)
        val tv = lan.device("b-tv", this, group)
        val phone = lan.device("c-phone", this)
        tv.store.put("camera/1", "Hall")

        // Either one can show the code: the device already syncing keeps its group.
        camera.engine.startPairing()
        val waiting = phone.engine.status.first { it.waiting.isNotEmpty() }.waiting.single()
        assertEquals(PairResult.Paired, phone.engine.pair(waiting, camera.engine.status.value.code!!))

        assertEquals(group.tag, camera.group?.tag)
        assertEquals(group.tag, phone.group?.tag)
        phone.store.records.first { it["camera/1"]?.value == "Hall" }
    }

    @Test
    fun aWrongCodeIsRefused() = runTest {
        val lan = Lan()
        val phone = lan.device("a-phone", this)
        val tv = lan.device("b-tv", this)
        tv.engine.startPairing()
        val waiting = phone.engine.status.first { it.waiting.isNotEmpty() }.waiting.single()
        val wrong = generateSequence { PairingCode.create(lan.random) }.first { it != tv.engine.status.value.code }

        assertEquals(PairResult.WrongCode, phone.engine.pair(waiting, wrong))
        assertEquals(false, tv.engine.status.value.paired)
        assertEquals(false, phone.engine.status.value.paired)
    }

    @Test
    fun theCodeChangesAfterFiveWrongTries() = runTest {
        val lan = Lan()
        val phone = lan.device("a-phone", this)
        val tv = lan.device("b-tv", this)
        tv.engine.startPairing()
        val first = tv.engine.status.value.code
        val waiting = phone.engine.status.first { it.waiting.isNotEmpty() }.waiting.single()
        repeat(5) { phone.engine.pair(waiting, PairingCode.parse("22222222")!!) }
        tv.engine.status.first { it.code != first && it.code != null }
    }

    @Test
    fun theOldestIdleConnectionMakesWayForAnother() = runTest {
        val lan = Lan()
        val group = SyncGroup.create(lan.random)
        val desktop = lan.device("z-desktop", this, group)
        runCurrent()
        val idle = List(MAX_NEWCOMERS) { lan.network.connect("lan", 1) }
        runCurrent()

        lan.join(group, "a-phone")

        assertNull(idle.first().read())
        // Before the time any of them has is up.
        assertEquals(0, testScheduler.currentTime)
        assertEquals(listOf("a-phone"), desktop.engine.status.first { it.connected.isNotEmpty() }.connected.map { it.id })
    }

    @Test
    fun idleConnectionsDontPushOutDevicesThatAreSyncing() = runTest {
        val lan = Lan()
        val group = SyncGroup.create(lan.random)
        val desktop = lan.device("z-desktop", this, group)
        runCurrent()
        val phones = List(MAX_NEWCOMERS + 1) { "phone-$it" }
        val channels = phones.map { lan.join(group, it) }

        repeat(MAX_NEWCOMERS * 2) { lan.network.connect("lan", 1) }
        runCurrent()

        assertEquals(phones, desktop.engine.status.value.connected.map { it.id })
        desktop.store.put("camera/1", "Hall")
        for (channel in channels) assertEquals(listOf("camera/1"), channel.nextState(group)?.map { it.key })
    }

    @Test
    fun onlySoManyPairingAttemptsWaitTheirTurn() = runTest {
        val lan = Lan()
        val tv = lan.device("b-tv", this)
        runCurrent()
        tv.engine.startPairing()

        val attempts = List(MAX_NEWCOMERS * 2) {
            lan.network.connect("lan", 1).also { it.write(byteArrayOf(SyncMessage.PAIR) + ByteArray(64)) }
        }

        // The one being answered, and those there's room for behind it.
        assertEquals(MAX_NEWCOMERS + 1, attempts.count { it.read() != null })
    }

    @Test
    fun aPairingUnderWayIsFinishedHoweverManyConnect() = runTest {
        val lan = Lan()
        val group = SyncGroup.create(lan.random)
        val tv = lan.device("b-tv", this)
        runCurrent()
        tv.engine.startPairing()
        val join = SyncMessage.Join(Base64.encode(group.key), "a-phone", "a-phone", fresh = false)
        val sealed = SyncGroup.seal(tv.engine.status.first { it.code != null }.code!!.key("b-tv"), SyncMessage.encode(join), lan.random)
        val phone = lan.network.connect("lan", 1)
        phone.write(byteArrayOf(SyncMessage.PAIR) + sealed)

        // These come in while the TV works out the code's key.
        repeat(MAX_NEWCOMERS * 2) { lan.network.connect("lan", 1) }

        assertEquals(SyncMessage.PAIR, phone.read()?.first())
        assertEquals(group, tv.group)
    }

    @Test
    fun aDeviceSeenButNotWaitingIsListedAsNearby() = runTest {
        val lan = Lan()
        val desktop = lan.device("a-desktop", this)
        val tv = lan.device("b-tv", this)

        // Neither is waiting to pair, so each one can only see the other.
        val seen = desktop.engine.status.first { it.nearby.isNotEmpty() }
        assertEquals(listOf("b-tv"), seen.nearby.map { it.device.name })
        assertEquals(emptyList(), seen.waiting)
        assertEquals(listOf("a-desktop"), tv.engine.status.first { it.nearby.isNotEmpty() }.nearby.map { it.device.name })

        // Once it waits, it moves from nearby to waiting: there's something to tap.
        tv.engine.startPairing()
        val offering = desktop.engine.status.first { it.waiting.isNotEmpty() }
        assertEquals(listOf("b-tv"), offering.waiting.map { it.device.name })
        assertEquals(emptyList(), offering.nearby)
    }

    @Test
    fun aGroupDeviceThatIsntSyncingIsStillListedAsSeen() = runTest {
        val lan = Lan()
        val group = SyncGroup.create(lan.random)
        val desktop = lan.device("a-desktop", this, group)
        val tv = lan.device("b-tv", this, group)
        desktop.engine.status.first { it.connected.isNotEmpty() }

        // While they're syncing it shows as connected, not as merely seen.
        assertEquals(listOf("b-tv"), desktop.engine.status.value.connected.map { it.name })
        assertEquals(emptyList(), desktop.engine.status.value.seen)

        // A device of this group that this one never dials, because the smaller id dials: it is
        // on the network and not syncing, which the screen should say rather than going quiet.
        lan.adverts.update {
            it + ("0-phone" to SyncAdvert(SyncDevice("0-phone", "Old Phone"), 99, group.tag, pairing = false))
        }
        val seen = desktop.engine.status.first { it.seen.isNotEmpty() }
        assertEquals(listOf("Old Phone"), seen.seen.map { it.device.name })
        // It is in the group, so it never belongs in the "add a device" list.
        assertEquals(emptyList(), seen.nearby)
        assertEquals(listOf("b-tv"), seen.connected.map { it.name })
    }

    @Test
    fun aDeviceInTheSameGroupIsNotListedAsNearby() = runTest {
        val lan = Lan()
        val group = SyncGroup.create(lan.random)
        val desktop = lan.device("a-desktop", this, group)
        val tv = lan.device("b-tv", this, group)

        // It shows under "syncing with" instead.
        desktop.engine.status.first { it.connected.isNotEmpty() }
        assertEquals(emptyList(), desktop.engine.status.value.nearby)
        assertEquals(emptyList(), tv.engine.status.value.nearby)
    }

    @Test
    fun aDeviceThatLeftStopsSyncing() = runTest {
        val lan = Lan()
        val desktop = lan.device("a-desktop", this)
        val tv = lan.device("b-tv", this)
        tv.engine.startPairing()
        val waiting = desktop.engine.status.first { it.waiting.isNotEmpty() }.waiting.single()
        desktop.engine.pair(waiting, tv.engine.status.value.code!!)
        desktop.engine.status.first { it.connected.isNotEmpty() }

        tv.engine.leave()
        desktop.engine.status.first { it.connected.isEmpty() }
        desktop.store.put("camera/1", "Hall")
        tv.engine.status.first { !it.paired }
        assertNull(tv.store.records.first()["camera/1"])
    }

    @Test
    fun theNewestWriteWins() {
        val old = SyncRecord("camera/1", 10, "b", "old")
        val new = SyncRecord("camera/1", 11, "a", "new")
        val tie = SyncRecord("camera/1", 11, "c", "tie")
        assertEquals(listOf(new), SyncRecords.newer(mapOf("camera/1" to old), listOf(new)))
        assertEquals(emptyList(), SyncRecords.newer(mapOf("camera/1" to new), listOf(old)))
        assertEquals(listOf(tie), SyncRecords.newer(mapOf("camera/1" to old), listOf(new, tie)))
        assertEquals(12, SyncRecords.stamp(now = 5, known = listOf(old.updatedAt, new.updatedAt)))
    }

    @Test
    fun codesAreReadable() {
        val code = PairingCode.create(SecureRandom { Random.nextBytes(it) })
        assertEquals(PairingCode.LENGTH, code.text.length)
        assertEquals(code, PairingCode.parse(code.text.lowercase().chunked(4).joinToString("-")))
        assertNull(PairingCode.parse("0O1IL000"))
    }

    @Test
    fun eachDeviceIsListedOnceAsItIsNow() = runTest {
        val lan = Lan()
        val phone = lan.device("a-phone", this)
        // What the TV said before it started showing a code, still heard under its old name.
        lan.adverts.update { it + ("b-tv (old)" to SyncAdvert(SyncDevice("b-tv", "b-tv"), 9, null, pairing = false)) }
        val tv = lan.device("b-tv", this)
        tv.engine.startPairing()
        val status = phone.engine.status.first { it.waiting.isNotEmpty() }
        assertEquals(listOf("b-tv"), status.waiting.map { it.device.id })
        assertEquals(emptyList(), status.nearby)
        assertEquals(PairResult.Paired, phone.engine.pair(status.waiting.single(), tv.engine.status.value.code!!))

        // Already in the group and showing a code for another device: syncing, not waiting.
        tv.engine.startPairing()
        val after = phone.engine.status.first { it.connected.isNotEmpty() && tv.engine.status.value.code != null }
        assertEquals(emptyList(), after.waiting)
    }

    /** Devices on one pretend network: discovery is a shared list, connections are channels. */
    private class Lan {
        val random = SecureRandom { Random.nextBytes(it) }
        val adverts = MutableStateFlow<Map<String, SyncAdvert>>(emptyMap())
        val listeners = mutableMapOf<Int, Pair<CoroutineScope, suspend (SyncChannel) -> Unit>>()

        /** Connects to the first device as [id] would, and says hello. */
        suspend fun join(group: SyncGroup, id: String): SyncChannel {
            val channel = network.connect("lan", 1)
            channel.write(byteArrayOf(SyncMessage.SYNC) + group.seal(SyncMessage.encode(SyncMessage.Hello(id, id)), random))
            assertIs<SyncMessage.Hello>(channel.read()?.let(group::open)?.let(SyncMessage::decode))
            return channel
        }

        fun device(name: String, test: TestScope, group: SyncGroup? = null): Device {
            val device = Device(name, this, test, group)
            test.backgroundScope.launch { device.engine.run() }
            return device
        }

        val network = object : SyncNetwork {
            override suspend fun listen(scope: CoroutineScope, onConnection: suspend (SyncChannel) -> Unit): Int {
                val port = listeners.size + 1
                listeners[port] = scope to onConnection
                return port
            }

            override suspend fun connect(host: String, port: Int): SyncChannel {
                val (scope, onConnection) = listeners.getValue(port)
                val there = Channel<ByteArray>(Channel.UNLIMITED)
                val back = Channel<ByteArray>(Channel.UNLIMITED)
                scope.launch { onConnection(Pipe(there, back)) }
                return Pipe(back, there)
            }
        }

        inner class Discovery(private val id: String) : SyncDiscovery {
            override suspend fun advertise(adverts: Flow<SyncAdvert>) =
                adverts.collect { advert -> this@Lan.adverts.update { it + (id to advert) } }

            override fun browse(): Flow<List<SyncService>> = adverts.map { all -> all.values.map { SyncService(it, "lan") } }
        }
    }

    /** The records in the next state that has any, past heartbeats; `null` once the other side closes. */
    private suspend fun SyncChannel.nextState(group: SyncGroup): List<SyncRecord>? {
        while (true) {
            val message = read()?.let(group::open)?.let(SyncMessage::decode) ?: return null
            if (message is SyncMessage.State && message.records.isNotEmpty()) return message.records
        }
    }

    private class Pipe(private val incoming: Channel<ByteArray>, private val outgoing: Channel<ByteArray>) : SyncChannel {
        override suspend fun read() = incoming.receiveCatching().getOrNull()

        override suspend fun write(frame: ByteArray) = outgoing.send(frame)

        override fun close() {
            outgoing.close()
            incoming.cancel()
        }
    }

    private class Device(name: String, lan: Lan, test: TestScope, var group: SyncGroup?) {
        val store = Store(name)
        val engine = SyncEngine(
            me = SyncDevice(name, name),
            network = lan.network,
            discovery = lan.Discovery(name),
            store = store,
            settings = object : SyncSettings {
                override suspend fun group() = group

                override suspend fun setGroup(group: SyncGroup?) {
                    this@Device.group = group
                }
            },
            random = lan.random,
            dispatcher = StandardTestDispatcher(test.testScheduler),
        )
    }

    private class Store(private val device: String) : SyncStore {
        override val records = MutableStateFlow<Map<String, SyncRecord>>(emptyMap())
        private var clock = 0L

        /** Every list of records another device sent here. */
        val received = mutableListOf<List<SyncRecord>>()

        /** Whether [apply] fails, as a full disk would make it. */
        var refuse = false

        fun put(key: String, value: String?) = records.update {
            it + (key to SyncRecord(key, SyncRecords.stamp(++clock, it.values.map(SyncRecord::updatedAt)), device, value))
        }

        override suspend fun apply(records: List<SyncRecord>) {
            if (refuse) error("refused")
            received += records
            this.records.update { held -> held + SyncRecords.newer(held, records).associateBy { it.key } }
        }
    }
}
