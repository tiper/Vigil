package io.github.tiper.vigil.data.sync

import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.sync.SyncChannel
import io.github.tiper.vigil.sync.SyncNetwork
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.readByteArray
import io.ktor.utils.io.readInt
import io.ktor.utils.io.writeByteArray
import io.ktor.utils.io.writeInt
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Sync connections over TCP, each frame preceded by its length. It listens on every interface, so
 * devices on the same network can reach it; tests pass a loopback [host] to keep it on this machine.
 */
internal class KtorSyncNetwork(dispatcher: CoroutineDispatcher, private val host: String = "0.0.0.0") : SyncNetwork {
    private val selector by lazy { SelectorManager(dispatcher) }

    override suspend fun listen(scope: CoroutineScope, onConnection: suspend (SyncChannel) -> Unit): Int {
        val server = aSocket(selector).tcp().bind(InetSocketAddress(host, 0))
        scope.launch {
            try {
                while (true) {
                    val socket = server.accept()
                    launch { onConnection(FramedSocket(socket)) }
                }
            } finally {
                server.close()
            }
        }
        return (server.localAddress as InetSocketAddress).port
    }

    override suspend fun connect(host: String, port: Int): SyncChannel =
        FramedSocket(aSocket(selector).tcp().connect(host, port) { noDelay = true })

    private class FramedSocket(private val socket: Socket) : SyncChannel {
        private val input = socket.openReadChannel()
        private val output = socket.openWriteChannel()
        private val writing = Mutex()
        private var maxFrame = SyncChannel.MAX_FIRST_FRAME

        override suspend fun read(): ByteArray? = catching {
            val size = input.readInt()
            if (size !in 0..maxFrame) null else input.readByteArray(size).also { maxFrame = SyncChannel.MAX_FRAME }
        }.getOrNull()

        override suspend fun write(frame: ByteArray) = writing.withLock {
            output.writeInt(frame.size)
            output.writeByteArray(frame)
            output.flush()
        }

        override fun close() = socket.close()
    }
}
