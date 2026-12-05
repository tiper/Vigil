package io.github.tiper.vigil.data.sync

import io.github.tiper.vigil.data.PlatformContext
import io.github.tiper.vigil.sync.MdnsDiscovery
import io.github.tiper.vigil.sync.MdnsSocket
import io.github.tiper.vigil.sync.SecureRandom
import io.github.tiper.vigil.sync.SyncDiscovery
import java.net.DatagramPacket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal actual fun syncDiscovery(context: PlatformContext): SyncDiscovery = MdnsDiscovery(JvmMdnsSocket())

internal actual val secureRandom = SecureRandom { count -> ByteArray(count).also { java.security.SecureRandom().nextBytes(it) } }

internal actual fun deviceName(context: PlatformContext): String =
    runCatching { InetAddress.getLocalHost().hostName.substringBefore('.') }.getOrNull()?.takeIf { it.isNotBlank() && it != "localhost" }
        ?: System.getProperty("os.name")

/**
 * The JVM has no mDNS, so this joins the group itself, on every interface that can. The port is
 * shared with the system's own responder (Bonjour, Avahi), which the JVM allows by reusing it.
 */
internal class JvmMdnsSocket : MdnsSocket {
    private val group = InetAddress.getByName(MdnsSocket.GROUP)
    private val socket by lazy {
        MulticastSocket(null).apply {
            reuseAddress = true
            bind(InetSocketAddress(MdnsSocket.PORT))
            timeToLive = 255
            for (network in interfaces()) runCatching { joinGroup(InetSocketAddress(group, 0), network) }
        }.also { socket -> scope.launch { receive(socket) } }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val received = MutableSharedFlow<Pair<String, ByteArray>>(extraBufferCapacity = 64)

    override val packets: SharedFlow<Pair<String, ByteArray>>
        get() = received.also { socket }

    override suspend fun send(packet: ByteArray) = withContext(Dispatchers.IO) {
        for (network in interfaces()) {
            runCatching {
                socket.setNetworkInterface(network)
                socket.send(DatagramPacket(packet, packet.size, group, MdnsSocket.PORT))
            }
        }
    }

    override fun addresses(): List<String> =
        interfaces().flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().map { it.hostAddress }

    private fun receive(socket: MulticastSocket) {
        val buffer = ByteArray(9000)
        while (true) {
            val packet = DatagramPacket(buffer, buffer.size)
            runCatching { socket.receive(packet) }.onFailure { return }
            received.tryEmit(packet.address.hostAddress to packet.data.copyOf(packet.length))
        }
    }

    private fun interfaces(): List<NetworkInterface> = NetworkInterface.networkInterfaces().toList().filter {
        it.isUp && !it.isLoopback && it.supportsMulticast() && !it.isVirtual &&
            it.inetAddresses.toList().any { address -> address is Inet4Address }
    }
}
