package io.github.tiper.vigil.sync

/**
 * Just enough multicast DNS (RFC 6762) and DNS-SD (RFC 6763) to advertise and find Vigil's
 * service, for platforms with no system service for it (desktop, the webOS service). Apple's
 * Bonjour and Android's NSD speak the same thing, so all of them find each other.
 */
internal object Mdns {
    const val A = 1
    const val PTR = 12
    const val TXT = 16
    const val SRV = 33
    const val ANY = 255

    /** The longest name DNS allows, in bytes as sent, its closing 0 included. */
    private const val MAX_NAME = 255

    val SERVICE = "${SyncDiscovery.SERVICE_TYPE}.local"

    sealed interface Record {
        val name: String
        val ttl: Long
    }

    data class Ptr(override val name: String, override val ttl: Long, val target: String) : Record

    data class Srv(override val name: String, override val ttl: Long, val port: Int, val target: String) : Record

    data class Txt(override val name: String, override val ttl: Long, val entries: Map<String, String>) : Record

    data class Address(override val name: String, override val ttl: Long, val ip: String) : Record

    class Question(val name: String, val type: Int)

    class Packet(val response: Boolean, val questions: List<Question>, val records: List<Record>)

    fun query(service: String = SERVICE): ByteArray = Writer().apply {
        header(response = false, questions = 1, answers = 0)
        name(service)
        u16(PTR)
        u16(1)
    }.bytes()

    /** A full answer for [advert]: PTR, then SRV, TXT and the addresses, so one packet is enough. */
    fun announce(advert: SyncAdvert, addresses: List<String>, ttl: Long): ByteArray {
        val instance = instanceName(advert.device.id)
        val host = hostName(advert.device.id)
        val ipv4 = addresses.mapNotNull(::ipv4Bytes)
        return Writer().apply {
            header(response = true, questions = 0, answers = 3 + ipv4.size)
            record(SERVICE, PTR, ttl, unique = false) { name(instance) }
            record(instance, SRV, ttl, unique = true) {
                u16(0)
                u16(0)
                u16(advert.port)
                name(host)
            }
            record(instance, TXT, ttl, unique = true) {
                for ((key, value) in advert.txt()) {
                    val entry = "$key=$value".encodeToByteArray().let { if (it.size > 255) it.copyOf(255) else it }
                    byte(entry.size)
                    bytes(entry)
                }
            }
            for (ip in ipv4) record(host, A, ttl, unique = true) { bytes(ip) }
        }.bytes()
    }

    /** Whether [packet] asks about [advert]: the service type, its instance or its host. */
    fun asksFor(packet: Packet, advert: SyncAdvert): Boolean = !packet.response && packet.questions.any { question ->
        val name = question.name.lowercase()
        (name == SERVICE.lowercase() && question.type in setOf(PTR, ANY)) ||
            name == instanceName(advert.device.id).lowercase() ||
            name == hostName(advert.device.id).lowercase()
    }

    fun instanceName(deviceId: String) = "$deviceId.$SERVICE"

    /** Whether [name] is an instance of Vigil's service, whoever made it. */
    fun isInstance(name: String) = name.endsWith(".$SERVICE", ignoreCase = true)

    fun hostName(deviceId: String) = "vigil-${deviceId.take(8)}.local"

    fun parse(packet: ByteArray): Packet? = runCatching {
        val reader = Reader(packet)
        reader.u16() // id
        val flags = reader.u16()
        val questions = reader.u16()
        val counts = reader.u16() + reader.u16() + reader.u16()
        val asked = List(questions) { Question(reader.name(), reader.u16().also { reader.u16() }) }
        val records = (0 until counts).mapNotNull { reader.record() }
        Packet(response = flags and 0x8000 != 0, asked, records)
    }.getOrNull()

    private fun ipv4Bytes(ip: String): ByteArray? {
        val parts = ip.split('.').mapNotNull { it.toIntOrNull() }
        return if (parts.size == 4 && parts.all { it in 0..255 }) ByteArray(4) { parts[it].toByte() } else null
    }

    private class Writer {
        private val out = ArrayList<Byte>()

        fun header(response: Boolean, questions: Int, answers: Int) {
            u16(0)
            u16(if (response) 0x8400 else 0)
            u16(questions)
            u16(answers)
            u16(0)
            u16(0)
        }

        fun record(name: String, type: Int, ttl: Long, unique: Boolean, data: Writer.() -> Unit) {
            name(name)
            u16(type)
            u16(if (unique) 0x8001 else 1) // the top bit: "flush what you cached for this name"
            u16((ttl shr 16).toInt())
            u16(ttl.toInt())
            val rdata = Writer().apply(data).bytes()
            u16(rdata.size)
            bytes(rdata)
        }

        fun name(name: String) {
            for (label in name.trimEnd('.').split('.')) {
                val bytes = label.encodeToByteArray()
                byte(bytes.size)
                bytes(bytes)
            }
            byte(0)
        }

        fun u16(value: Int) {
            byte(value shr 8)
            byte(value)
        }

        fun byte(value: Int) {
            out += value.toByte()
        }

        fun bytes(bytes: ByteArray) {
            for (byte in bytes) out += byte
        }

        fun bytes(): ByteArray = out.toByteArray()
    }

    private class Reader(private val packet: ByteArray) {
        private var position = 0

        fun u8(): Int = packet[position++].toInt() and 0xFF

        fun u16(): Int = (u8() shl 8) or u8()

        fun u32(): Long = (u16().toLong() shl 16) or u16().toLong()

        fun name(): String {
            val labels = ArrayList<String>()
            var at = position
            var jumped = false
            var jumps = 0
            var size = 0
            while (true) {
                val length = packet[at].toInt() and 0xFF
                when {
                    length == 0 -> {
                        if (!jumped) position = at + 1
                        return labels.joinToString(".")
                    }
                    length and 0xC0 == 0xC0 -> {
                        // A pointer to a name earlier in the packet.
                        check(++jumps < 32)
                        if (!jumped) position = at + 2
                        jumped = true
                        at = ((length and 0x3F) shl 8) or (packet[at + 1].toInt() and 0xFF)
                    }
                    else -> {
                        // Pointers could otherwise spell a name of megabytes.
                        size += 1 + length
                        check(size < MAX_NAME) // with room for the 0 that ends it
                        labels += packet.copyOfRange(at + 1, at + 1 + length).decodeToString()
                        at += 1 + length
                    }
                }
            }
        }

        fun record(): Record? {
            val name = name()
            val type = u16()
            u16() // class
            val ttl = u32()
            val length = u16()
            val end = position + length
            val record = when (type) {
                PTR -> Ptr(name, ttl, name())
                SRV -> {
                    u16()
                    u16()
                    val port = u16()
                    Srv(name, ttl, port, name())
                }
                TXT -> {
                    val entries = HashMap<String, String>()
                    while (position < end) {
                        val size = u8()
                        val entry = packet.copyOfRange(position, position + size).decodeToString()
                        position += size
                        val separator = entry.indexOf('=')
                        if (separator > 0) entries[entry.substring(0, separator)] = entry.substring(separator + 1)
                    }
                    Txt(name, ttl, entries)
                }
                A -> if (length == 4) Address(name, ttl, (0 until 4).joinToString(".") { (packet[position + it].toInt() and 0xFF).toString() }) else null
                else -> null
            }
            position = end
            return record
        }
    }
}
