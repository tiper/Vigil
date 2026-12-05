package io.github.tiper.vigil.data.onvif

import io.github.tiper.vigil.data.platform.platformIoDispatcher
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.Datagram
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.aSocket
import io.ktor.utils.io.core.buildPacket
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.coroutineScope
import kotlinx.io.readByteArray
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

internal actual val wsDiscoverySupported: Boolean = true

internal actual suspend fun multicastProbe(probe: ByteArray, group: String, port: Int, timeout: Duration): List<Pair<String, ByteArray>> =
    // UDP is lossy; send the probe a few times.
    probe(probe, List(3) { listOf(group) }, port, timeout)

internal actual suspend fun unicastProbe(probe: ByteArray, hosts: List<String>, port: Int, timeout: Duration): List<Pair<String, ByteArray>> =
    if (hosts.isEmpty()) emptyList() else probe(probe, List(2) { hosts }, port, timeout)

/** Sends [probe] to each round of [rounds] in turn, a moment apart, while gathering replies until [timeout]. */
private suspend fun probe(probe: ByteArray, rounds: List<List<String>>, port: Int, timeout: Duration): List<Pair<String, ByteArray>> {
    val responses = mutableListOf<Pair<String, ByteArray>>()
    SelectorManager(platformIoDispatcher).use { selector ->
        aSocket(selector).udp().bind(InetSocketAddress("0.0.0.0", 0)).use { socket ->
            withTimeoutOrNull(timeout) {
                coroutineScope {
                    launch {
                        for (round in rounds) {
                            for (host in round) {
                                // One that can't be sent to, such as an address no route reaches, is skipped.
                                runCatching { socket.send(Datagram(buildPacket { write(probe) }, InetSocketAddress(host, port))) }
                            }
                            delay(300.milliseconds)
                        }
                    }
                    while (true) {
                        val reply = socket.receive()
                        val from = (reply.address as? InetSocketAddress)?.resolveAddress()?.joinToString(".") { (it.toInt() and 0xFF).toString() }
                        responses += from.orEmpty() to reply.packet.readByteArray()
                    }
                }
            }
        }
    }
    return responses
}
