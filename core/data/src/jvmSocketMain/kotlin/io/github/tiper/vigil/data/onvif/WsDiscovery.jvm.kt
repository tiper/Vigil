package io.github.tiper.vigil.data.onvif

import io.github.tiper.vigil.data.network.multicastInterfaces
import io.github.tiper.vigil.data.platform.platformIoDispatcher
import java.io.IOException
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Asks from [port] itself, having joined [group] on every interface that can, so a reply comes in
 * whether a device sends it back to the sender or to the whole group. With [port] taken, by a
 * maker's own tool say, this is [multicastProbe], which hears only the replies sent back.
 */
internal actual suspend fun joinedMulticastProbe(probe: ByteArray, group: String, port: Int, timeout: Duration): List<Pair<String, ByteArray>> =
    withContext(platformIoDispatcher) {
        val address = InetAddress.getByName(group)
        val networks = multicastInterfaces()
        runCatching { joined(address, port, networks) }.getOrNull()?.use { socket ->
            // UDP is lossy; the probe goes a few times, a moment apart, and out of every interface,
            // as a multicast goes out of only one. With none known, the system picks.
            // Started even if the search is cancelled first, so its finally always closes the socket;
            // it then sends nothing.
            val sending = launch(start = CoroutineStart.ATOMIC) {
                try {
                    ensureActive()
                    repeat(3) {
                        for (network in networks.ifEmpty { listOf(null) }) runCatching {
                            network?.let { socket.networkInterface = it }
                            socket.send(DatagramPacket(probe, probe.size, address, port))
                        }
                        delay(300.milliseconds)
                    }
                    awaitCancellation()
                } finally {
                    // Closing ends a receive at once, so a search that's given up doesn't hold on.
                    socket.close()
                }
            }
            val deadline = TimeSource.Monotonic.markNow() + timeout
            val buffer = ByteArray(9000)
            buildList {
                while (deadline.hasNotPassedNow()) {
                    val packet = DatagramPacket(buffer, buffer.size)
                    try {
                        socket.soTimeout = (deadline - TimeSource.Monotonic.markNow()).inWholeMilliseconds.coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
                        socket.receive(packet)
                    } catch (_: IOException) {
                        // Timed out, or closed.
                        break
                    }
                    add(packet.address.hostAddress to packet.data.copyOf(packet.length))
                }
            }.also { sending.cancel() }
        } ?: multicastProbe(probe, group, port, timeout)
    }

private fun joined(group: InetAddress, port: Int, networks: List<NetworkInterface>): MulticastSocket = MulticastSocket(null).apply {
    try {
        reuseAddress = true
        bind(InetSocketAddress(port))
        for (network in networks) runCatching { joinGroup(InetSocketAddress(group, 0), network) }
    } catch (e: Exception) {
        close()
        throw e
    }
}
