package io.github.tiper.vigil.data.onvif

import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.ktor.http.decodeURLPart
import kotlin.time.Duration
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid

/** Whether this platform can send UDP multicast. */
internal expect val wsDiscoverySupported: Boolean

/** Multicasts [probe] to [group]:[port] and returns every reply received within [timeout], with the address it came from. */
internal expect suspend fun multicastProbe(probe: ByteArray, group: String, port: Int, timeout: Duration): List<Pair<String, ByteArray>>

/**
 * As [multicastProbe], but also hears the replies sent to the whole [group] rather than back to the
 * sender, as some devices answer, where the platform can join the group.
 */
internal expect suspend fun joinedMulticastProbe(probe: ByteArray, group: String, port: Int, timeout: Duration): List<Pair<String, ByteArray>>

/** Sends [probe] to each of [hosts] at [port] and returns every reply received within [timeout], with the address it came from. */
internal expect suspend fun unicastProbe(probe: ByteArray, hosts: List<String>, port: Int, timeout: Duration): List<Pair<String, ByteArray>>

/**
 * Every other address on the networks of [addresses] (`a.b.c.d/prefix`), for asking each device
 * directly: a phone asleep drops what's multicast, but not what's sent to it. Networks bigger than
 * [MOST_NEIGHBOURS] addresses are left out, and so is a VPN's address of its own.
 */
internal fun neighbours(addresses: List<String>): List<String> = addresses.flatMap { cidr ->
    val ip = cidr.substringBefore('/').split('.').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 4 } ?: return@flatMap emptyList()
    val prefix = cidr.substringAfter('/', "").toIntOrNull()?.takeIf { it in 1..30 } ?: return@flatMap emptyList()
    val size = 1L shl (32 - prefix)
    if (size > MOST_NEIGHBOURS) return@flatMap emptyList()
    val own = ip.fold(0L) { acc, part -> acc shl 8 or part.toLong() }
    val network = own and (0xFFFFFFFFL shl (32 - prefix) and 0xFFFFFFFFL)
    // Not the network's own address nor its broadcast, and not this device.
    (network + 1 until network + size - 1).filter { it != own }.map { host -> (3 downTo 0).joinToString(".") { (host shr (8 * it) and 0xFF).toString() } }
}.distinct()

private const val MOST_NEIGHBOURS = 1024L

/** ONVIF device discovery (WS-Discovery 2005/04, NetworkVideoTransmitter). */
internal object WsDiscovery {
    const val GROUP = "239.255.255.250"
    const val PORT = 3702

    @OptIn(ExperimentalUuidApi::class)
    fun probe(): String =
        """<?xml version="1.0" encoding="UTF-8"?>""" +
            """<e:Envelope xmlns:e="http://www.w3.org/2003/05/soap-envelope" xmlns:w="http://schemas.xmlsoap.org/ws/2004/08/addressing" """ +
            """xmlns:d="http://schemas.xmlsoap.org/ws/2005/04/discovery" xmlns:dn="http://www.onvif.org/ver10/network/wsdl">""" +
            "<e:Header><w:MessageID>uuid:${Uuid.random()}</w:MessageID>" +
            """<w:To e:mustUnderstand="true">urn:schemas-xmlsoap-org:ws:2005:04:discovery</w:To>""" +
            """<w:Action e:mustUnderstand="true">http://schemas.xmlsoap.org/ws/2005/04/discovery/Probe</w:Action></e:Header>""" +
            "<e:Body><d:Probe><d:Types>dn:NetworkVideoTransmitter</d:Types></d:Probe></e:Body></e:Envelope>"

    fun parse(response: String): List<DiscoveredDevice> {
        val xml = runCatching { XmlElement.parse(response) }.getOrNull() ?: return emptyList()
        return xml.findAll("ProbeMatch").mapNotNull { match ->
            val addresses = match.child("XAddrs")?.text?.split(Regex("\\s+")).orEmpty().filter { it.startsWith("http") }
            // Prefer IPv4: IPv6 link-local addresses rarely work from apps.
            val address = addresses.firstOrNull { '[' !in it } ?: addresses.firstOrNull() ?: return@mapNotNull null
            val scopes = match.child("Scopes")?.text?.split(Regex("\\s+")).orEmpty()
            DiscoveredDevice(
                url = address,
                name = scopes.scope("name"),
                hardware = scopes.scope("hardware"),
            )
        }
    }

    private fun List<String>.scope(key: String): String? =
        firstNotNullOfOrNull { it.substringAfter("onvif://www.onvif.org/$key/", "").ifEmpty { null } }
            ?.decodeURLPart()
            ?.replace('_', ' ')
}
