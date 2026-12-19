package io.github.tiper.vigil.domain.model

/**
 * The private network a camera is on, as `192.168.1.x`, when this device has no address on it: the
 * camera can then only be reached through something that knows the way there, such as a VPN.
 *
 * `null` when [address] is a name or a public address (which say nothing of where the camera is),
 * when the device shares a network with it, and when the device's own addresses aren't known.
 *
 * @param address the camera's host, or a whole address to take it from.
 * @param deviceAddresses this device's IPv4 addresses with their prefix lengths, like `192.168.1.20/24`.
 */
fun otherNetwork(address: String, deviceAddresses: List<String>): String? {
    val camera = privateAddress(address) ?: return null
    val networks = deviceAddresses.mapNotNull { device ->
        val ip = ipv4(device.substringBefore('/')) ?: return@mapNotNull null
        val prefix = device.substringAfter('/', "").toIntOrNull()?.takeIf { it in 0..32 } ?: return@mapNotNull null
        ip to prefix
    }
    if (networks.isEmpty() || networks.any { (ip, prefix) -> sameNetwork(camera, ip, prefix) }) return null
    return networkName(camera)
}

/** The private network [address] is on, as [otherNetwork] words it; `null` for a name or a public address. */
fun privateNetwork(address: String): String? = privateAddress(address)?.let(::networkName)

private fun privateAddress(address: String): Int? = ipv4(hostAndPort(address).first)?.takeIf(::isPrivate)

private fun networkName(ip: Int): String = "${ip ushr 24}.${ip ushr 16 and 0xFF}.${ip ushr 8 and 0xFF}.x"

private fun ipv4(text: String): Int? {
    val parts = text.split('.').map { part -> part.takeIf { it.length in 1..3 && it.all(Char::isDigit) }?.toInt()?.takeIf { it <= 255 } ?: return null }
    return parts.takeIf { it.size == 4 }?.fold(0) { ip, part -> ip shl 8 or part }
}

/** The ranges set aside for home and office networks (RFC 1918). */
private fun isPrivate(ip: Int): Boolean =
    sameNetwork(ip, 10 shl 24, 8) || sameNetwork(ip, (172 shl 24) or (16 shl 16), 12) || sameNetwork(ip, (192 shl 24) or (168 shl 16), 16)

private fun sameNetwork(a: Int, b: Int, prefix: Int): Boolean = prefix == 0 || (a xor b) ushr (32 - prefix) == 0
