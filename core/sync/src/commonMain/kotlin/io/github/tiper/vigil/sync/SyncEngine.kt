package io.github.tiper.vigil.sync

import io.github.tiper.vigil.sync.SyncMessage.Companion.PAIR
import io.github.tiper.vigil.sync.SyncMessage.Companion.REFUSED
import io.github.tiper.vigil.sync.SyncMessage.Companion.SYNC
import kotlin.coroutines.cancellation.CancellationException
import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Where sync stands, for the Sync screen. */
data class SyncStatus(
    /** Whether this device is in a group. */
    val paired: Boolean = false,
    /** The group's devices this one is syncing with right now. */
    val connected: List<SyncDevice> = emptyList(),
    /** Devices nearby that are waiting to be paired. */
    val waiting: List<SyncService> = emptyList(),
    /**
     * Other Vigil devices on this network that aren't waiting to be paired, and so can't be
     * paired from here yet. Worth showing: seeing one is how the user knows it's the other
     * device's turn, rather than that nothing was found.
     */
    val nearby: List<SyncService> = emptyList(),
    /**
     * This group's devices that are on the network but aren't syncing: seen and not connected.
     * They belong beside [connected], not in [nearby] — they're already paired, there's nothing
     * to do with them, and saying nothing about one reads as "gone" when it is sitting right there.
     */
    val seen: List<SyncService> = emptyList(),
    /** The code this device shows while it waits to be paired. */
    val code: PairingCode? = null,
)

private fun SyncService.inGroup(group: SyncGroup?): Boolean = advert.group != null && advert.group == group?.tag

enum class PairResult { Paired, WrongCode, Unreachable }

/**
 * Keeps this device's [SyncStore] the same as every other device's in its group, while [run]
 * runs: it advertises the device, finds the group's others, connects to them and trades
 * records with each, whenever either side changes: everything when they connect, then only
 * what changed.
 *
 * Between two devices, the one with the smaller id connects, so there's one connection per pair.
 */
class SyncEngine(
    private val me: SyncDevice,
    private val network: SyncNetwork,
    private val discovery: SyncDiscovery,
    private val store: SyncStore,
    private val settings: SyncSettings,
    private val random: SecureRandom,
    private val dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    private val group = MutableStateFlow<SyncGroup?>(null)
    private val code = MutableStateFlow<PairingCode?>(null)
    private val nearby = MutableStateFlow<List<SyncService>>(emptyList())
    private val connected = MutableStateFlow<Map<String, SyncDevice>>(emptyMap())
    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    private val sessions = Mutex()
    private val sessionJobs = mutableMapOf<String, Job>()
    private val dialing = mutableSetOf<String>()
    private val pairing = Mutex()
    private var wrongCodes = 0

    /**
     * Connections still to show they're from a paired device, or waiting their turn to pair, the
     * oldest first. Anything on the network can open them, so there's only so much room. When it's
     * full the oldest makes way, so idle ones can't keep a device out.
     */
    private val newcomers = MutableStateFlow<List<Job>>(emptyList())

    suspend fun run(): Nothing = coroutineScope {
        group.value = settings.group()
        launch {
            combine(group, code, nearby, connected) { group, code, nearby, connected ->
                SyncStatus(
                    paired = group != null,
                    connected = connected.values.sortedBy { it.name },
                    // One already in this group has nothing to pair: it's showing a code for someone else.
                    waiting = nearby.filter { it.advert.pairing && !it.inGroup(group) }.sortedBy { it.device.name },
                    // A device already in this group belongs under "syncing with", not here.
                    nearby = nearby
                        .filterNot { it.advert.pairing || it.inGroup(group) }
                        .sortedBy { it.device.name },
                    seen = nearby
                        .filter { it.inGroup(group) && it.device.id !in connected }
                        .sortedBy { it.device.name },
                    code = code,
                )
            }.collect { _status.value = it }
        }
        val port = network.listen(this) { channel -> accept(channel) }
        launch { discovery.advertise(combine(group, code) { group, code -> SyncAdvert(me, port, group?.tag, code != null) }) }
        launch {
            discovery.browse().collect { services ->
                // A device that announces itself again, as when it starts showing a code, can be heard
                // under its old advert and its new one for a while: the one heard last is what it is now.
                nearby.value = services.filter { it.device.id != me.id }.asReversed().distinctBy { it.device.id }.asReversed()
            }
        }
        launch { dialPeers(this) }
        awaitCancellation()
    }

    /** Shows a code and waits for another device to pair this one with it. */
    fun startPairing() {
        wrongCodes = 0
        code.value = PairingCode.create(random)
    }

    fun stopPairing() {
        code.value = null
    }

    /**
     * Pairs this device and [waiting], a device showing [code], into one group: this device's, or
     * when it has none, the waiting device's, so it doesn't matter which of them shows the code.
     */
    // Callers may be on a UI thread, where Android forbids network calls.
    suspend fun pair(waiting: SyncService, code: PairingCode): PairResult = withContext(dispatcher) {
        val fresh = group.value == null
        val group = group.value ?: SyncGroup.create(random)
        val key = code.key(waiting.device.id)
        val reply = try {
            val channel = network.connect(waiting.host, waiting.advert.port)
            try {
                val join = SyncMessage.Join(Base64.encode(group.key), me.id, me.name, fresh)
                channel.write(byteArrayOf(PAIR) + SyncGroup.seal(key, SyncMessage.encode(join), random))
                withTimeoutOrNull(TIMEOUT) { channel.read() }
            } finally {
                channel.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return@withContext PairResult.Unreachable
        if (reply.size == 1 && reply[0] == REFUSED) return@withContext PairResult.WrongCode
        val welcome = reply.takeIf { it.firstOrNull() == PAIR }
            ?.let { SyncGroup.open(key, it.copyOfRange(1, it.size)) }
            ?.let(SyncMessage::decode) as? SyncMessage.Welcome
            ?: return@withContext PairResult.Unreachable
        setGroup(welcome.groupKey?.let(::groupFrom) ?: group)
        PairResult.Paired
    }

    /** Stops syncing. The cameras stay on this device; the others carry on without it. */
    suspend fun leave() {
        code.value = null
        setGroup(null)
    }

    private fun groupFrom(key: String): SyncGroup? =
        runCatching { Base64.decode(key) }.getOrNull()?.takeIf { it.size == SyncGroup.KEY_SIZE }?.let(::SyncGroup)

    private suspend fun setGroup(new: SyncGroup?) {
        if (group.value == new) return
        settings.setGroup(new)
        group.value = new
    }

    private suspend fun dialPeers(scope: CoroutineScope) {
        val retry = flow {
            while (true) {
                emit(Unit)
                delay(RETRY)
            }
        }
        combine(nearby, group, retry) { nearby, group, _ -> nearby to group }.collect { (nearby, group) ->
            if (group == null) return@collect
            for (peer in nearby) {
                val id = peer.device.id
                if (peer.advert.group != group.tag || id <= me.id) continue
                val dial = sessions.withLock { (id !in dialing && id !in sessionJobs).also { if (it) dialing += id } }
                if (dial) scope.launch { dial(peer, group) }
            }
        }
    }

    private suspend fun dial(peer: SyncService, group: SyncGroup) {
        try {
            val channel = network.connect(peer.host, peer.advert.port)
            try {
                channel.write(byteArrayOf(SYNC) + group.seal(SyncMessage.encode(SyncMessage.Hello(me.id, me.name)), random))
                val hello = withTimeoutOrNull(TIMEOUT) { channel.read() }?.let(group::open)?.let(SyncMessage::decode)
                if (hello is SyncMessage.Hello) session(channel, group, SyncDevice(hello.id, hello.name))
            } finally {
                channel.close()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Unreachable for now; the next retry tries again.
        } finally {
            sessions.withLock { dialing -= peer.device.id }
        }
    }

    private suspend fun accept(channel: SyncChannel) {
        val job = currentCoroutineContext().job
        newcomers.getAndUpdate { (it + job).takeLast(MAX_NEWCOMERS) }.dropLast(MAX_NEWCOMERS - 1).forEach(Job::cancel)
        try {
            val first = withTimeoutOrNull(TIMEOUT) { channel.read() } ?: return
            val payload = first.copyOfRange(1, first.size)
            when (first.firstOrNull()) {
                SYNC -> {
                    val group = group.value ?: return
                    val hello = group.open(payload)?.let(SyncMessage::decode) as? SyncMessage.Hello ?: return
                    // Pushed out just now: answering would end the session this device already has.
                    if (job !in newcomers.getAndUpdate { it - job }) return
                    channel.write(group.seal(SyncMessage.encode(SyncMessage.Hello(me.id, me.name)), random))
                    session(channel, group, SyncDevice(hello.id, hello.name))
                }
                PAIR -> pairing.withLock {
                    // Its turn has come, and there's one at a time: others arriving mustn't end it half-way.
                    if (job !in newcomers.getAndUpdate { it - job }) return
                    acceptPairing(channel, payload)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The other side went away mid-way.
        } finally {
            newcomers.update { it - job }
            channel.close()
        }
    }

    private suspend fun acceptPairing(channel: SyncChannel, payload: ByteArray) {
        val code = code.value ?: return channel.write(byteArrayOf(REFUSED))
        val key = withContext(dispatcher) { code.key(me.id) }
        val join = SyncGroup.open(key, payload)?.let(SyncMessage::decode) as? SyncMessage.Join
        val offered = join?.let { groupFrom(it.groupKey) }
        if (offered == null) {
            // A few wrong tries and the code changes, so it can't be guessed.
            if (++wrongCodes >= MAX_WRONG_CODES) startPairing()
            return channel.write(byteArrayOf(REFUSED))
        }
        this.code.value = null
        // A device that had no group joins this one's, rather than taking this one out of it.
        val kept = group.value?.takeIf { join.fresh }
        setGroup(kept ?: offered)
        val welcome = SyncMessage.Welcome(me.id, me.name, kept?.let { Base64.encode(it.key) })
        channel.write(byteArrayOf(PAIR) + SyncGroup.seal(key, SyncMessage.encode(welcome), random))
    }

    /** Trades records with [peer] until either side goes, or this device leaves [group]. */
    private suspend fun session(channel: SyncChannel, group: SyncGroup, peer: SyncDevice) = coroutineScope {
        val job = coroutineContext.job
        sessions.withLock {
            // A newer connection to the same device replaces an older one that may be dead.
            sessionJobs.put(peer.id, job)?.cancel()
            dialing -= peer.id
            connected.update { it + (peer.id to peer) }
        }
        try {
            val heartbeat = flow {
                while (true) {
                    delay(HEARTBEAT)
                    emit(SyncMessage.State(emptyList()))
                }
            }
            // What the other side is known to hold: what it sent, and what it was sent. Only what
            // it lacks goes across, so it gets everything once and then just the changes, and
            // never its own records back. An older version, which sends everything each time,
            // takes the changes alike.
            val held = HashMap<String, SyncRecord>()
            val heldLock = Mutex()
            fun hold(records: Collection<SyncRecord>) {
                for (record in records) {
                    val known = held[record.key]
                    if (known == null || record.isNewerThan(known)) held[record.key] = record
                }
            }
            val changes = store.records
                .map { records ->
                    heldLock.withLock {
                        records.values.filter { record -> held[record.key]?.let(record::isNewerThan) ?: true }.also(::hold)
                    }
                }
                .filter { it.isNotEmpty() }
                .map { SyncMessage.State(it) }
            val sending = launch {
                merge(changes, heartbeat).collect { message ->
                    channel.write(group.seal(SyncMessage.encode(message), random))
                }
            }
            val receiving = launch {
                while (true) {
                    // Silence for longer than a few heartbeats means the other side is gone.
                    val frame = withTimeoutOrNull(HEARTBEAT * 3) { channel.read() } ?: break
                    val message = group.open(frame)?.let(SyncMessage::decode) ?: break
                    if (message is SyncMessage.State && message.records.isNotEmpty()) {
                        // Before applying them, so the change they make here isn't sent back.
                        heldLock.withLock { hold(message.records) }
                        store.apply(message.records)
                    }
                }
            }
            val left = launch { this@SyncEngine.group.first { it != group } }
            select {
                sending.onJoin {}
                receiving.onJoin {}
                left.onJoin {}
            }
            coroutineContext.cancelChildren()
        } finally {
            sessions.withLock {
                if (sessionJobs[peer.id] == job) {
                    sessionJobs -= peer.id
                    connected.update { it - peer.id }
                }
            }
        }
    }

    private companion object {
        val TIMEOUT = 10.seconds
        val RETRY = 30.seconds
        val HEARTBEAT = 20.seconds
        const val MAX_WRONG_CODES = 5
    }
}

/** More than arrive together in a home. */
internal const val MAX_NEWCOMERS = 8
