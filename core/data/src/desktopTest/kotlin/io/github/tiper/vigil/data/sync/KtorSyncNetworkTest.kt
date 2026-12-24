package io.github.tiper.vigil.data.sync

import io.github.tiper.vigil.sync.SyncChannel
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.Socket
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Connections from this machine to itself. */
class KtorSyncNetworkTest {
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

    private fun connected(block: suspend (SyncChannel, DataOutputStream) -> Unit) = runBlocking {
        val accepted = CompletableDeferred<SyncChannel>()
        val port = KtorSyncNetwork(Dispatchers.IO).listen(this) { accepted.complete(it) }
        try {
            Socket(InetAddress.getLoopbackAddress(), port).use { socket ->
                withTimeout(10.seconds) { block(accepted.await(), DataOutputStream(socket.getOutputStream())) }
            }
        } finally {
            coroutineContext.cancelChildren()
        }
    }
}
