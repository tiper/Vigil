package io.github.tiper.vigil.android.devicecamera

import io.github.tiper.vigil.domain.model.DEVICE_CAMERA_ONVIF_PORT
import io.github.tiper.vigil.rtsp.wsSecurityDigest
import io.github.tiper.vigil.rtsp.server.HttpDigest
import io.github.tiper.vigil.rtsp.server.OnvifResponder
import io.github.tiper.vigil.rtsp.server.OnvifTime
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * Talks to the real socket, the way a recorder does: the responder is well covered on its own, so
 * what's left to prove is that a request off the wire reaches it and the answer gets back.
 */
class OnvifServiceTest {
    private var still: ByteArray? = JPEG
    private var stillsTaken = 0
    private var failing = false
    private var beforeStill: suspend () -> Unit = {}

    private val responder = OnvifResponder(
        username = "viewer",
        password = "secret",
        uuid = "1234",
        name = "Test phone",
        streamUrl = { host -> "rtsp://$host:8554/camera" },
        servicePort = DEVICE_CAMERA_ONVIF_PORT,
        stillUrl = { host -> "http://$host:$DEVICE_CAMERA_ONVIF_PORT/snapshot.jpg" },
        now = { OnvifTime(2026, 11, 14, 9, 30, 5) },
    )

    @Test
    fun answersASoapCallOverTheWire() = served { reply ->
        val answer = reply(call("GetSystemDateAndTime"))
        assertTrue(answer.startsWith("HTTP/1.1 200 OK"), answer)
        assertTrue("application/soap+xml" in answer, answer)
        assertTrue("<tt:Year>2026</tt:Year>" in answer, answer)
    }

    @Test
    fun turnsAwayACallWithoutASignIn() = served { reply ->
        val answer = reply(call("GetStreamUri"))
        assertTrue(answer.startsWith("HTTP/1.1 401"), answer)
    }

    @Test
    fun handsOutTheStreamToAClientThatSignedIn() = served { reply ->
        val answer = reply(signedIn("GetStreamUri"))
        assertTrue(answer.startsWith("HTTP/1.1 200 OK"), answer)
        assertTrue("rtsp://127.0.0.1:8554/camera" in answer, answer)
    }

    /** Where the service of the test that's running listens. */
    private var port = 0

    /**
     * Runs the service for the length of one test, on the loopback address only, and on a port the
     * system picks: the camera's own may still be held by the last test's service, or by these
     * tests in another build.
     */
    private fun served(test: (reply: (String) -> String) -> Unit): Unit = runBlocking {
        // Where the requests go. A JVM that prefers IPv6 would give ::1 for the loopback address.
        val server = ServerSocket(0, 0, InetAddress.getByName("127.0.0.1"))
        port = server.localPort
        val serving = launch(Dispatchers.IO) {
            serveOnvif(
                responder,
                isLocal = { it.isLoopbackAddress },
                stillSignIn = HttpDigest("viewer", "secret"),
                still = {
                    stillsTaken++
                    beforeStill()
                    check(!failing) { "The camera broke" }
                    still
                },
                server = server,
            )
        }
        try {
            // A listening socket queues connections until they're accepted, so there's nothing to wait for.
            withTimeout(TIMEOUT) { test(::ask) }
        } finally {
            // Gone before the next test starts, rather than still answering.
            serving.cancelAndJoin()
            // Should the test fail before the service starts, nothing else closes it.
            server.close()
        }
    }

    @Test
    fun handsOutASnapshotAsAJpegToWhoeverSignsIn() = served { _ ->
        val reply = signedGet(STILL_PATH)
        assertTrue(reply.startsWith("HTTP/1.1 200 OK"), reply)
        assertTrue("Content-Type: image/jpeg" in reply, reply)
        assertTrue("Cache-Control: no-store" in reply, reply)
    }

    @Test
    fun aSnapshotNeedsTheCamerasSignIn() = served { _ ->
        val reply = get(STILL_PATH)
        assertTrue(reply.startsWith("HTTP/1.1 401"), reply)
        assertTrue("WWW-Authenticate: Digest realm=\"Vigil\"" in reply, reply)
        assertFalse("image/jpeg" in reply, reply)
        // Nor was the camera woken for it.
        assertEquals(0, stillsTaken)
    }

    @Test
    fun aSnapshotIsNotForTheWrongPassword() = served { _ ->
        val reply = signedGet(STILL_PATH, password = "wrong")
        assertTrue(reply.startsWith("HTTP/1.1 401"), reply)
        assertEquals(0, stillsTaken)
    }

    @Test
    fun aRecorderPollingStillsSignsInWithTheNonceItWasGiven() = served { _ ->
        val challenge = get(STILL_PATH)
        repeat(3) { count ->
            val reply = get(STILL_PATH, digest(challenge, "GET", STILL_PATH, nc = count + 1))
            assertTrue(reply.startsWith("HTTP/1.1 200 OK"), reply)
        }
    }

    @Test
    fun saysSoWhenThereIsNoPictureYet() = served { _ ->
        still = null
        val reply = signedGet(STILL_PATH)
        assertTrue(reply.startsWith("HTTP/1.1 503"), reply)
    }

    @Test
    fun aRequestWithABadNonceDoesNotStopTheService() = served { reply ->
        val answer = reply(signedIn("GetStreamUri", nonce = "%%% not base64"))
        assertTrue(answer.startsWith("HTTP/1.1 401"), answer)
        assertTrue(reply(call("GetSystemDateAndTime")).startsWith("HTTP/1.1 200 OK"))
    }

    @Test
    fun oneRequestThatFailsDoesNotStopTheService() = served { reply ->
        failing = true
        // The connection is dropped without an answer…
        assertEquals("", signedGet(STILL_PATH))
        // …and the next recorder is answered as ever.
        failing = false
        assertTrue(reply(call("GetSystemDateAndTime")).startsWith("HTTP/1.1 200 OK"))
        assertTrue(signedGet(STILL_PATH).startsWith("HTTP/1.1 200 OK"))
    }

    @Test
    fun slowConnectionsDoNotKeepARecorderWaiting() = served { reply ->
        // More than there are threads for blocking calls, each a request that never ends.
        val slow = List(80) { halfARequest() }
        try {
            val asked = TimeSource.Monotonic.markNow()
            assertTrue(reply(call("GetSystemDateAndTime")).startsWith("HTTP/1.1 200 OK"))
            assertTrue(asked.elapsedNow() < 5.seconds, "Answered after ${asked.elapsedNow()}")
        } finally {
            slow.forEach(Socket::close)
        }
    }

    @Test
    fun aRecorderWaitingForItsAnswerIsNotPutOutByOthers() {
        val asked = CountDownLatch(1)
        val answer = CompletableDeferred<Unit>()
        beforeStill = {
            asked.countDown()
            answer.await()
        }
        served { reply ->
            val waiting = CompletableFuture.supplyAsync { signedGet(STILL_PATH) }
            assertTrue(asked.await(TIMEOUT, TimeUnit.MILLISECONDS))
            val slow = List(20) { halfARequest() }
            try {
                // Answered after those connected, so by now they've all been taken in.
                assertTrue(reply(call("GetSystemDateAndTime")).startsWith("HTTP/1.1 200 OK"))
                answer.complete(Unit)
                assertTrue(waiting.get(TIMEOUT, TimeUnit.MILLISECONDS).startsWith("HTTP/1.1 200 OK"))
            } finally {
                slow.forEach(Socket::close)
            }
        }
    }

    @Test
    fun stopsWithARequestHalfArrived() = stopsWith { reply ->
        halfARequest().also {
            // Answered after that one connected, so by now it's been taken in.
            assertTrue(reply(call("GetSystemDateAndTime")).startsWith("HTTP/1.1 200 OK"))
        }
    }

    @Test
    fun stopsWithAPictureNobodyReads() {
        // More than the connection holds by itself, so sending it waits on whoever asked.
        still = ByteArray(64 * 1024 * 1024)
        stopsWith {
            val request = getRequest(STILL_PATH, digest(get(STILL_PATH), "GET", STILL_PATH))
            Socket("127.0.0.1", port).apply {
                getOutputStream().write(request.encodeToByteArray())
                // The answer has begun, and the rest stays unread.
                assertEquals('H'.code, getInputStream().read())
            }
        }
    }

    /** Stops the service with what [open] returns still connected: well before a request's own time is up. */
    private fun stopsWith(open: (reply: (String) -> String) -> Socket) {
        val connected = CompletableFuture<Socket>()
        val stopped = CompletableFuture.runAsync { served { reply -> connected.complete(open(reply)) } }
        val socket = connected.get(TIMEOUT, TimeUnit.MILLISECONDS)
        try {
            stopped.get(3, TimeUnit.SECONDS)
        } finally {
            socket.close()
        }
    }

    private fun halfARequest() = Socket("127.0.0.1", port).apply { getOutputStream().write("POST /onvif".encodeToByteArray()) }

    @Test
    fun tellsOnvifClientsWhereTheSnapshotIs(): Unit = runBlocking {
        val answer = responder.answer(signedIn("GetSnapshotUri"), "10.0.0.9")
        assertEquals(200, answer.status)
        assertTrue("http://10.0.0.9:$DEVICE_CAMERA_ONVIF_PORT/snapshot.jpg" in answer.body, answer.body)
    }

    @Test
    fun aDeviceThatCannotMakeStillsDoesNotClaimTo(): Unit = runBlocking {
        val plain = OnvifResponder(
            username = "viewer",
            password = "secret",
            uuid = "1234",
            name = "Test phone",
            streamUrl = { "rtsp://x" },
            servicePort = DEVICE_CAMERA_ONVIF_PORT,
            now = { OnvifTime(2026, 11, 14, 9, 30, 5) },
        )
        val answer = plain.answer(signedIn("GetSnapshotUri"), "10.0.0.9")
        assertEquals(400, answer.status)
        assertTrue("ActionNotSupported" in answer.body, answer.body)
    }

    @Test
    fun saysThisDeviceIsOnTheSameNetworkAsItself() {
        val mine = addressFacing(InetAddress.getLocalHost())
        // On a machine with no network at all there's nothing to find, and nothing to assert.
        if (mine != null) assertEquals(InetAddress.getLocalHost().hostAddress, mine)
    }

    @Test
    fun aPeerOnNoNetworkOfOursIsAnsweredFromWhereItsReached() {
        // A documentation address, on no network here: as a phone's VPN address would be.
        val far = InetAddress.getByName("203.0.113.7")
        val route = runCatching { java.net.DatagramSocket().use { it.connect(far, 9); it.localAddress } }.getOrNull()
        // Without a route out there's nothing to find, and nothing to assert.
        if (route == null || route.isAnyLocalAddress) return
        assertEquals(route.hostAddress, addressFacing(far))
    }

    /** Sends one request to the service and reads the whole answer back. */
    private fun send(head: String, body: ByteArray = ByteArray(0)): String =
        Socket("127.0.0.1", port).use { socket ->
            // A service that never answers fails the test rather than hanging it.
            socket.soTimeout = TIMEOUT.toInt()
            socket.getOutputStream().apply {
                write(head.encodeToByteArray())
                if (body.isNotEmpty()) write(body)
                flush()
            }
            socket.getInputStream().readBytes().decodeToString()
        }

    private fun ask(body: String): String = body.encodeToByteArray().let { payload ->
        send(
            "POST /onvif/device_service HTTP/1.1\r\nHost: 127.0.0.1\r\n" +
                "Content-Type: application/soap+xml\r\nContent-Length: ${payload.size}\r\n\r\n",
            payload,
        )
    }

    /** A plain GET, as a recorder polling a snapshot address sends. */
    private fun get(path: String, authorization: String? = null): String =
        send(getRequest(path, authorization))

    private fun getRequest(path: String, authorization: String?) =
        "GET $path HTTP/1.1\r\nHost: 127.0.0.1\r\n${authorization?.let { "Authorization: $it\r\n" }.orEmpty()}\r\n"

    /** A GET signed in with Digest, as a recorder does: asked once, then signed with the nonce it was given. */
    private fun signedGet(path: String, password: String = "secret"): String =
        get(path, digest(get(path), "GET", path, password = password))

    /** The `Authorization` a Digest client answers [challenge] (a whole 401 reply) with. */
    private fun digest(challenge: String, method: String, uri: String, password: String = "secret", nc: Int = 1): String {
        val nonce = Regex("nonce=\"([^\"]+)\"").find(challenge)?.groupValues?.get(1) ?: error("no challenge in $challenge")
        val count = nc.toString().padStart(8, '0')
        val cnonce = "0a4f113b"
        val ha1 = md5("viewer:Vigil:$password")
        val ha2 = md5("$method:$uri")
        val response = md5("$ha1:$nonce:$count:$cnonce:auth:$ha2")
        return "Digest username=\"viewer\", realm=\"Vigil\", nonce=\"$nonce\", uri=\"$uri\", qop=auth, " +
            "nc=$count, cnonce=\"$cnonce\", response=\"$response\", algorithm=MD5"
    }

    private fun md5(text: String) = MessageDigest.getInstance("MD5").digest(text.encodeToByteArray()).joinToString("") { "%02x".format(it) }

    private fun call(action: String) =
        """<?xml version="1.0"?><s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope">""" +
            """<s:Body><$action xmlns="http://www.onvif.org/ver10/device/wsdl"/></s:Body></s:Envelope>"""

    private fun signedIn(action: String, nonce: String? = null): String {
        val bytes = byteArrayOf(9, 9, 9, 9)
        val created = "2026-11-14T09:30:05Z"
        val digest = wsSecurityDigest(bytes, created, "secret")
        return """<?xml version="1.0"?><s:Envelope xmlns:s="http://www.w3.org/2003/05/soap-envelope">""" +
            "<s:Header><Security><UsernameToken><Username>viewer</Username>" +
            "<Password>$digest</Password><Nonce>${nonce ?: Base64.encode(bytes)}</Nonce><Created>$created</Created>" +
            "</UsernameToken></Security></s:Header>" +
            """<s:Body><$action xmlns="http://www.onvif.org/ver10/media/wsdl"/></s:Body></s:Envelope>"""
    }

    private companion object {
        const val TIMEOUT = 15_000L

        /** The two bytes every JPEG starts with; nothing here decodes it. */
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0x00, 0x01)
    }
}
