package io.github.tiper.vigil.relay

import io.github.tiper.vigil.sync.MdnsSocket
import io.github.tiper.vigil.sync.SecureRandom
import io.github.tiper.vigil.sync.SyncChannel
import io.github.tiper.vigil.sync.SyncNetwork
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch

internal val nodeRandom = SecureRandom { count -> bytesOf(require("crypto").randomBytes(count)).copyOf() }

/** Sync connections over Node's `net`, each frame preceded by its length, as the apps send them. */
internal object NodeSyncNetwork : SyncNetwork {
    private val net = require("net")

    override suspend fun listen(scope: CoroutineScope, onConnection: suspend (SyncChannel) -> Unit): Int {
        val listening = CompletableDeferred<Int>()
        val server = net.createServer { socket: dynamic -> scope.launch { onConnection(FramedSocket(socket)) } }
        server.listen(0, "0.0.0.0") { listening.complete(server.address().port as Int) }
        scope.coroutineContext[kotlinx.coroutines.Job]?.invokeOnCompletion { server.close() }
        return listening.await()
    }

    override suspend fun connect(host: String, port: Int): SyncChannel {
        val socket = net.connect(port, host)
        val connected = CompletableDeferred<Unit>()
        socket.on("connect") { connected.complete(Unit) }
        socket.on("error") { error: dynamic -> connected.completeExceptionally(Exception(error.code as String? ?: "Connection failed")) }
        try {
            connected.await()
        } catch (e: Throwable) {
            socket.destroy()
            throw e
        }
        return FramedSocket(socket)
    }

    private class FramedSocket(private val socket: dynamic) : SyncChannel {
        private val frames = Channel<ByteArray>(Channel.UNLIMITED)
        private var pending = ByteArray(0)

        init {
            socket.setNoDelay(true)
            socket.on("data") { chunk: dynamic -> receive(bytesOf(chunk).copyOf()) }
            socket.on("error") { _: dynamic -> frames.close() }
            socket.on("close") { frames.close() }
        }

        private fun receive(chunk: ByteArray) {
            pending += chunk
            while (pending.size >= 4) {
                val size = (pending[0].toInt() and 0xFF shl 24) or (pending[1].toInt() and 0xFF shl 16) or
                    (pending[2].toInt() and 0xFF shl 8) or (pending[3].toInt() and 0xFF)
                if (size !in 0..SyncChannel.MAX_FRAME) return close()
                if (pending.size < 4 + size) return
                frames.trySend(pending.copyOfRange(4, 4 + size))
                pending = pending.copyOfRange(4 + size, pending.size)
            }
        }

        override suspend fun read(): ByteArray? = frames.receiveCatching().getOrNull()

        override suspend fun write(frame: ByteArray) {
            val size = frame.size
            socket.write(bufferOf(byteArrayOf((size shr 24).toByte(), (size shr 16).toByte(), (size shr 8).toByte(), size.toByte()) + frame))
        }

        override fun close() {
            socket.destroy()
        }
    }
}

/** mDNS over Node's `dgram`, sharing port 5353 with the TV's own responder if it has one. */
internal class NodeMdnsSocket : MdnsSocket {
    private val os = require("os")
    private val received = MutableSharedFlow<Pair<String, ByteArray>>(extraBufferCapacity = 64)
    private val socket: dynamic = require("dgram").createSocket(jsObject("type" to "udp4", "reuseAddr" to true))

    init {
        socket.on("message") { message: dynamic, from: dynamic -> received.tryEmit((from.address as String) to bytesOf(message).copyOf()) }
        socket.on("error") { _: dynamic -> }
        socket.bind(MdnsSocket.PORT) {
            socket.setMulticastTTL(255)
            socket.setMulticastLoopback(true)
            for (address in addresses()) {
                try {
                    socket.addMembership(MdnsSocket.GROUP, address)
                } catch (_: Throwable) {
                    // Already a member through another address on the same interface.
                }
            }
        }
    }

    override val packets: SharedFlow<Pair<String, ByteArray>> = received

    override suspend fun send(packet: ByteArray) {
        for (address in addresses()) {
            try {
                socket.setMulticastInterface(address)
                socket.send(bufferOf(packet), MdnsSocket.PORT, MdnsSocket.GROUP)
            } catch (_: Throwable) {
                // That interface went away.
            }
        }
    }

    override fun addresses(): List<String> {
        val interfaces = os.networkInterfaces()
        val names = js("Object.keys")(interfaces).unsafeCast<Array<String>>()
        return names.flatMap { name ->
            interfaces[name].unsafeCast<Array<dynamic>>()
                .filter { (it.family == "IPv4" || it.family == 4) && it.internal != true }
                .map { it.address as String }
        }
    }
}
