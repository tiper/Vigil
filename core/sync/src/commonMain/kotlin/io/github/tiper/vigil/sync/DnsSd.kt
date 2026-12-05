package io.github.tiper.vigil.sync

/** A DNS-SD service instance, as one mDNS answer describes it. */
data class DnsSdService(val instance: String, val host: String, val port: Int)

/** Asking once for other devices' services over mDNS, such as cameras announcing RTSP. */
object DnsSd {
    /**
     * A question for every instance of [serviceType] (e.g. `_rtsp._tcp`). Sent from any port
     * but 5353, it's answered straight back to that port (RFC 6762 §6.7), so no group to join.
     */
    fun query(serviceType: String): ByteArray = Mdns.query("$serviceType.local")

    /** The instances of [serviceType] that [packet], from [source], gives an address and port for. */
    fun services(packet: ByteArray, source: String, serviceType: String): List<DnsSdService> {
        val records = Mdns.parse(packet)?.takeIf { it.response }?.records ?: return emptyList()
        val service = "$serviceType.local"
        val srv = records.filterIsInstance<Mdns.Srv>().associateBy { it.name.lowercase() }
        val addresses = records.filterIsInstance<Mdns.Address>().associate { it.name.lowercase() to it.ip }
        return records.filterIsInstance<Mdns.Ptr>()
            .filter { it.name.equals(service, ignoreCase = true) && it.ttl > 0 }
            .mapNotNull { ptr ->
                val target = srv[ptr.target.lowercase()] ?: return@mapNotNull null
                val instance = if (ptr.target.endsWith(".$service", ignoreCase = true)) ptr.target.dropLast(service.length + 1) else ptr.target
                DnsSdService(instance, addresses[target.target.lowercase()] ?: source, target.port)
            }
    }
}
