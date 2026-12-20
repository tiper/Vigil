package io.github.tiper.vigil.data.onvif

import io.github.tiper.vigil.data.platform.platformIoDispatcher
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/**
 * Asks from SADP's own port, having joined its group, so a reply comes in whether a device sends it
 * back to the sender or to the whole group. With the port taken, by Hikvision's own tool say,
 * only the replies sent back to the sender are heard.
 */
internal actual suspend fun sadpProbe(probe: ByteArray, timeout: Duration): List<Pair<String, ByteArray>> = withContext(platformIoDispatcher) {
    val socket = runCatching { joined() }.getOrNull() ?: return@withContext multicastProbe(probe, Sadp.GROUP, Sadp.PORT, timeout)
    socket.use {
        val group = InetAddress.getByName(Sadp.GROUP)
        val replies = mutableListOf<Pair<String, ByteArray>>()
        val buffer = ByteArray(MAX_REPLY)
        val start = TimeSource.Monotonic.markNow()
        var sent = 0
        while (isActive) {
            val elapsed = start.elapsedNow()
            if (elapsed >= timeout) break
            // UDP is lossy; the probe goes a few times, a moment apart.
            if (sent < SENDS && elapsed >= RESEND * sent) {
                // Out of every interface, as a multicast goes out of one; with none known, the system's choice.
                for (network in interfaces().ifEmpty { listOf(null) }) runCatching {
                    network?.let { socket.networkInterface = it }
                    socket.send(DatagramPacket(probe, probe.size, group, Sadp.PORT))
                }
                sent++
            }
            val wait = if (sent < SENDS) minOf(timeout, RESEND * sent) - elapsed else timeout - elapsed
            socket.soTimeout = wait.inWholeMilliseconds.coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
            val packet = DatagramPacket(buffer, buffer.size)
            try {
                socket.receive(packet)
            } catch (_: SocketTimeoutException) {
                continue
            }
            replies += packet.address.hostAddress to packet.data.copyOf(packet.length)
        }
        replies
    }
}

private fun joined(): MulticastSocket = MulticastSocket(null).apply {
    try {
        reuseAddress = true
        bind(InetSocketAddress(Sadp.PORT))
        val group = InetSocketAddress(InetAddress.getByName(Sadp.GROUP), 0)
        for (network in interfaces()) runCatching { joinGroup(group, network) }
    } catch (e: Exception) {
        close()
        throw e
    }
}

private fun interfaces(): List<NetworkInterface> = runCatching {
    NetworkInterface.getNetworkInterfaces().toList().filter {
        it.isUp && !it.isLoopback && it.supportsMulticast() && it.inetAddresses.toList().any { address -> address is Inet4Address }
    }
}.getOrDefault(emptyList())

private const val SENDS = 3
private val RESEND = 300.milliseconds
private const val MAX_REPLY = 9000
