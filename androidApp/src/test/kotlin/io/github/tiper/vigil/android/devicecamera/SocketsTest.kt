package io.github.tiper.vigil.android.devicecamera

import io.github.tiper.vigil.rtsp.server.RtspServer
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** Connects to the real listener, as viewers do and as whatever else is on the network may. */
class SocketsTest {
    private val connections = mutableListOf<Socket>()

    @Test
    fun connectionsThatNeverSignInDoNotKeepAViewerOut() = served { port ->
        repeat(20) { connect(port).ask("OPTIONS") }
        assertEquals(200, connect(port).signIn())
    }

    @Test
    fun viewersSignedInStayOnHoweverManyConnect() = served { port ->
        val viewers = List(8) { connect(port).also { viewer -> assertEquals(200, viewer.signIn()) } }
        repeat(20) { connect(port).ask("OPTIONS") }
        for (viewer in viewers) assertEquals(200, viewer.ask("OPTIONS").status)
    }

    @Test
    fun aNinthViewerIsToldThereIsNoRoomUntilOneLeaves() = served { port ->
        val viewers = List(8) { connect(port).also { viewer -> assertEquals(200, viewer.signIn()) } }
        assertEquals(453, connect(port).signIn())
        viewers.first().close()
        // The listener hears of it a moment later.
        val deadline = System.nanoTime() + TIMEOUT_MS * 1_000_000L
        while (connect(port).signIn() != 200) check(System.nanoTime() < deadline) { "The place was never given up" }
    }

    /** Runs the listener for the length of one test, on the loopback address and a port the system picks. */
    private fun served(test: (port: Int) -> Unit): Unit = runBlocking {
        val listener = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
        val server = RtspServer("viewer", "secret", "/camera", nonce = { "n" }).apply { parameterSets(byteArrayOf(0x67, 66, 0, 31), byteArrayOf(0x68)) }
        val serving = launch(Dispatchers.IO) { listener.accept(isLocal = { it.isLoopbackAddress }, serve = server::serve) }
        try {
            test(listener.localPort)
        } finally {
            connections.forEach(Socket::close)
            serving.cancelAndJoin()
            listener.close()
        }
    }

    private fun connect(port: Int) = Socket("127.0.0.1", port).also {
        // A listener that never answers fails the test rather than hanging it.
        it.soTimeout = TIMEOUT_MS
        connections += it
    }

    /** Signs in as a viewer does, once asked to; returns how that was answered. */
    private fun Socket.signIn(): Int {
        val nonce = checkNotNull(Regex("nonce=\"([^\"]+)\"").find(ask("DESCRIBE").text)).groupValues[1]
        val response = md5("${md5("viewer:Vigil:secret")}:$nonce:${md5("DESCRIBE:$ADDRESS")}")
        return ask("DESCRIBE", "Authorization: Digest username=\"viewer\", realm=\"Vigil\", nonce=\"$nonce\", uri=\"$ADDRESS\", response=\"$response\"\r\n").status
    }

    /** Sends one request and reads its whole answer, body included; a connection that was closed has none. */
    private fun Socket.ask(method: String, headers: String = ""): Answer {
        getOutputStream().write("$method $ADDRESS RTSP/1.0\r\nCSeq: 1\r\n$headers\r\n".encodeToByteArray())
        val input = getInputStream()
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) head.append(input.read().also { check(it >= 0) { "Turned away" } }.toChar())
        repeat(Regex("Content-Length: (\\d+)").find(head)?.groupValues?.get(1)?.toInt() ?: 0) { input.read() }
        return Answer(head.toString())
    }

    private class Answer(val text: String) {
        val status get() = text.split(' ')[1].toInt()
    }

    private fun md5(text: String) = MessageDigest.getInstance("MD5").digest(text.encodeToByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val ADDRESS = "rtsp://127.0.0.1:8554/camera"
        const val TIMEOUT_MS = 10_000
    }
}
