package io.github.tiper.vigil.data.rtsp

import io.github.tiper.vigil.rtsp.RtspException
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class KtorRtspConnectorTest {
    private val connector = rtspConnector(Dispatchers.IO)!!

    /** A camera that takes the connection and, once it's sent something, resets it rather than closing it. */
    private fun resetting(test: suspend (port: Int) -> Unit) = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
        val camera = thread {
            server.accept().use { socket ->
                socket.getInputStream().read()
                // Long enough for the test to be waiting on it: a reset that came before is read as the end.
                Thread.sleep(300)
                // Closing with no linger sends a reset, as a camera that crashes or restarts does.
                socket.setSoLinger(true, 0)
            }
        }
        runBlocking { withTimeout(10.seconds) { test(server.localPort) } }
        camera.join()
    }

    @Test
    fun aResetWhileReadingIsADroppedConnection() = resetting { port ->
        val transport = connector.connect("127.0.0.1", port, secure = false, certificate = null)
        transport.write(byteArrayOf(1))

        val error = assertFailsWith<RtspException> { transport.read(ByteArray(16), 0, 16) }

        assertEquals(RtspException.Reason.Dropped, error.reason)
        transport.close()
    }

    @Test
    fun aResetWhileWritingIsADroppedConnection() = resetting { port ->
        val transport = connector.connect("127.0.0.1", port, secure = false, certificate = null)
        transport.write(byteArrayOf(1))

        val error = assertFailsWith<RtspException> {
            repeat(50) {
                transport.write(ByteArray(64 * 1024))
                delay(20)
            }
        }

        assertEquals(RtspException.Reason.Dropped, error.reason)
        transport.close()
    }
}
