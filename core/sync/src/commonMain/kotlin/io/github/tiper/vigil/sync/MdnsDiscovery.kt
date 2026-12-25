package io.github.tiper.vigil.sync

import kotlin.time.ComparableTimeMark
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A UDP socket joined to the mDNS group, as each platform opens one. */
interface MdnsSocket {
    /** Packets arriving, with the address each came from. Hot: everyone collecting sees each one. */
    val packets: SharedFlow<Pair<String, ByteArray>>

    /** Sends to the mDNS group. */
    suspend fun send(packet: ByteArray)

    /** This device's IPv4 addresses on the local network. */
    fun addresses(): List<String>

    companion object {
        const val GROUP = "224.0.0.251"
        const val PORT = 5353
    }
}

/** [SyncDiscovery] over an [MdnsSocket]: for desktop and the webOS service. */
class MdnsDiscovery(
    private val socket: MdnsSocket,
    private val time: TimeSource.WithComparableMarks = TimeSource.Monotonic,
) : SyncDiscovery {
    override suspend fun advertise(adverts: Flow<SyncAdvert>) {
        var last: SyncAdvert? = null
        try {
            adverts.collectLatest { advert ->
                last = advert
                coroutineScope {
                    launch {
                        socket.packets.collect { (_, bytes) ->
                            val packet = Mdns.parse(bytes) ?: return@collect
                            if (Mdns.asksFor(packet, advert)) announce(advert, TTL)
                        }
                    }
                    // Announce twice, as RFC 6762 asks, then often enough to outlast missed packets.
                    announce(advert, TTL)
                    delay(1.seconds)
                    while (true) {
                        announce(advert, TTL)
                        delay(REANNOUNCE)
                    }
                }
            }
        } finally {
            // "Goodbye": tells the others to forget this device at once.
            last?.let { withContext(NonCancellable) { runCatching { announce(it, 0) } } }
        }
    }

    override fun browse(): Flow<List<SyncService>> = channelFlow {
        val seen = Seen(time)
        launch {
            for (wait in listOf(0, 1, 3)) {
                delay(wait.seconds)
                socket.send(Mdns.query())
            }
            while (true) {
                delay(REQUERY)
                socket.send(Mdns.query())
            }
        }
        val ticks = flow {
            while (true) {
                delay(10.seconds)
                emit(null)
            }
        }
        merge(socket.packets, ticks).collect { heard ->
            seen.expire()
            heard?.let { (source, bytes) ->
                Mdns.parse(bytes)?.takeIf { it.response }?.let { seen.add(it, source) }
            }
            send(seen.services())
        }
    }.distinctUntilChanged()

    private suspend fun announce(advert: SyncAdvert, ttl: Long) = socket.send(Mdns.announce(advert, socket.addresses(), ttl))

    /**
     * What's been heard so far: the service's instances until their time to live runs out, and hosts'
     * addresses until theirs does and no instance uses them.
     */
    private class Seen(private val time: TimeSource.WithComparableMarks) {
        /** By name in lowercase, as DNS doesn't tell capitals apart; so are the [addresses]. */
        private val instances = LinkedHashMap<String, Instance>()
        private val addresses = LinkedHashMap<String, Address>()

        /** Whatever order its records come in, an instance is kept from the first of them. */
        private data class Instance(
            val expires: ComparableTimeMark,
            /** When its advert last changed, so the list ends with the newest. */
            val changed: ComparableTimeMark,
            /** Where its PTR came from, `null` until one does: only then is it listed. */
            val source: String? = null,
            val port: Int? = null,
            val host: String? = null,
            /** What its TXT says, its port still to be filled in. Not the TXT itself, which can hold far more. */
            val advert: SyncAdvert? = null,
        )

        private class Address(val ip: String, val expires: ComparableTimeMark)

        fun add(packet: Mdns.Packet, source: String) {
            for (record in packet.records) {
                when (record) {
                    is Mdns.Ptr -> when {
                        !record.name.equals(Mdns.SERVICE, ignoreCase = true) || !Mdns.isInstance(record.target) -> Unit
                        record.ttl == 0L -> instances -= record.target.lowercase()
                        else -> instances.keep(record.target, instance(record.target, record).copy(expires = expiry(record), source = source))
                    }
                    is Mdns.Srv -> describe(record) { it.copy(port = record.port, host = record.target.lowercase()) }
                    is Mdns.Txt -> describe(record) { it.copy(advert = SyncAdvert.fromTxt(record.entries, port = 0)) }
                    is Mdns.Address -> if (record.ttl > 0) addresses.keep(record.name, Address(record.ip, expiry(record)))
                }
            }
        }

        /** Takes in what [record] says of its instance. One saying goodbye says nothing: the PTR's goodbye is what counts. */
        private fun describe(record: Mdns.Record, change: (Instance) -> Instance) {
            if (record.ttl == 0L || !Mdns.isInstance(record.name)) return
            val known = instance(record.name, record)
            val new = change(known)
            instances.keep(record.name, if (new == known) known else new.copy(changed = time.markNow()))
        }

        private fun instance(name: String, record: Mdns.Record) = instances[name.lowercase()] ?: Instance(expiry(record), time.markNow())

        /** Puts [value] last. Over the limit, the one heard longest ago goes; if it's still there, it's back when next heard. */
        private fun <V> LinkedHashMap<String, V>.keep(name: String, value: V) {
            remove(name.lowercase())
            put(name.lowercase(), value)
            if (size > MAX_KEPT) remove(keys.first())
        }

        fun expire() {
            instances.values.removeAll { it.expires.hasPassedNow() }
            val hosts = instances.values.mapTo(HashSet()) { it.host }
            addresses.entries.removeAll { (host, address) -> address.expires.hasPassedNow() && host !in hosts }
        }

        fun services(): List<SyncService> =
            instances.values.sortedBy { it.changed }.mapNotNull { instance ->
                val source = instance.source ?: return@mapNotNull null
                val port = instance.port ?: return@mapNotNull null
                val advert = instance.advert ?: return@mapNotNull null
                SyncService(advert.copy(port = port), addresses[instance.host]?.ip ?: source)
            }

        private fun expiry(record: Mdns.Record) = time.markNow() + record.ttl.coerceAtMost(4500).seconds
    }

    private companion object {
        const val TTL = 120L
        val REANNOUNCE = 60.seconds
        val REQUERY = 30.seconds

        /** How many instances, and addresses, are kept: far more than a home has. */
        const val MAX_KEPT = 256
    }
}
