package io.github.tiper.vigil.sync

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
class MdnsDiscovery(private val socket: MdnsSocket) : SyncDiscovery {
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
        val seen = Seen()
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
        launch {
            while (true) {
                delay(10.seconds)
                if (seen.expire()) send(seen.services())
            }
        }
        socket.packets.collect { (source, bytes) ->
            val packet = Mdns.parse(bytes)?.takeIf { it.response } ?: return@collect
            if (seen.add(packet, source)) send(seen.services())
        }
    }

    private suspend fun announce(advert: SyncAdvert, ttl: Long) = socket.send(Mdns.announce(advert, socket.addresses(), ttl))

    /** What's been heard so far: records by name, until their time to live runs out. */
    private class Seen {
        private val lock = Mutex()
        private val instances = HashMap<String, TimeSource.Monotonic.ValueTimeMark>()
        private val srv = HashMap<String, Mdns.Srv>()
        private val txt = HashMap<String, Mdns.Txt>()
        private val addresses = HashMap<String, String>()
        private val sources = HashMap<String, String>()

        /** When each instance's advert last changed, so the list ends with the newest. */
        private val heard = HashMap<String, TimeSource.Monotonic.ValueTimeMark>()

        suspend fun add(packet: Mdns.Packet, source: String): Boolean = lock.withLock {
            var changed = false
            for (record in packet.records) {
                when (record) {
                    is Mdns.Ptr -> if (record.name.equals(Mdns.SERVICE, ignoreCase = true)) {
                        changed = changed || record.target !in instances || record.ttl == 0L
                        if (record.ttl == 0L) instances -= record.target else instances[record.target] = expiry(record.ttl)
                        sources[record.target] = source
                    }
                    is Mdns.Srv -> if (srv.put(record.name, record) != record) {
                        changed = true
                        heard[record.name] = TimeSource.Monotonic.markNow()
                    }
                    is Mdns.Txt -> if (txt.put(record.name, record) != record) {
                        changed = true
                        heard[record.name] = TimeSource.Monotonic.markNow()
                    }
                    is Mdns.Address -> changed = changed or (addresses.put(record.name.lowercase(), record.ip) != record.ip)
                }
            }
            changed
        }

        suspend fun expire(): Boolean = lock.withLock {
            val gone = instances.filterValues { it.hasPassedNow() }.keys
            instances -= gone
            gone.isNotEmpty()
        }

        suspend fun services(): List<SyncService> = lock.withLock {
            instances.keys.sortedBy { heard[it] }.mapNotNull { instance ->
                val srv = srv[instance] ?: return@mapNotNull null
                val advert = SyncAdvert.fromTxt(txt[instance]?.entries ?: return@mapNotNull null, srv.port) ?: return@mapNotNull null
                val host = addresses[srv.target.lowercase()] ?: sources[instance] ?: return@mapNotNull null
                SyncService(advert, host)
            }
        }

        private fun expiry(ttl: Long) = TimeSource.Monotonic.markNow() + ttl.coerceAtMost(4500).seconds
    }

    private companion object {
        const val TTL = 120L
        val REANNOUNCE = 60.seconds
        val REQUERY = 30.seconds
    }
}
