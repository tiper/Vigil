package io.github.tiper.vigil.data.sync

import io.github.tiper.vigil.sync.SyncChannel
import java.io.DataOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield

/** Connections from this machine to itself, on a listener the network can't reach. */
class KtorSyncNetworkTest {
    @Test
    fun theListenerCantBeReachedFromTheNetwork() = runBlocking {
        val address = NetworkInterface.networkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.firstOrNull { it is Inet4Address } ?: return@runBlocking
        val port = network.listen(this) {}
        try {
            assertFailsWith<IOException> { Socket().use { it.connect(InetSocketAddress(address, port), 5_000) } }
        } finally {
            yield() // Lets the accept loop start, so cancelling it closes the listener.
            coroutineContext.cancelChildren()
        }
    }

    @Test
    fun aFirstFrameTooBigForAGreetingIsRefusedBeforeItArrives() = connected { channel, output ->
        output.writeInt(SyncChannel.MAX_FIRST_FRAME + 1)

        assertNull(channel.read())
    }

    @Test
    fun theFramesAfterTheFirstCanBeBigger() = connected { channel, output ->
        output.writeInt(1)
        output.write(1)
        output.writeInt(SyncChannel.MAX_FIRST_FRAME + 1)
        output.write(ByteArray(SyncChannel.MAX_FIRST_FRAME + 1))

        assertEquals(1, channel.read()?.size)
        assertEquals(SyncChannel.MAX_FIRST_FRAME + 1, channel.read()?.size)
    }

    private val loopback = InetAddress.getLoopbackAddress()
    private val network = KtorSyncNetwork(Dispatchers.IO, loopback.hostAddress)

    private fun connected(block: suspend (SyncChannel, DataOutputStream) -> Unit) = runBlocking {
        val accepted = CompletableDeferred<SyncChannel>()
        val port = network.listen(this) { accepted.complete(it) }
        try {
            Socket(loopback, port).use { socket ->
                withTimeout(10.seconds) { block(accepted.await(), DataOutputStream(socket.getOutputStream())) }
            }
        } finally {
            coroutineContext.cancelChildren()
        }
    }
}
