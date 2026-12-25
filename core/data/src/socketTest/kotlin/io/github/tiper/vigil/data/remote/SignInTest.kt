package io.github.tiper.vigil.data.remote

import io.github.tiper.vigil.data.di.DataProviders
import io.github.tiper.vigil.data.platform.platformIoDispatcher
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.rtsp.server.HttpDigest
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.content.TextContent
import io.ktor.network.selector.SelectorManager
import io.ktor.network.sockets.InetSocketAddress
import io.ktor.network.sockets.Socket
import io.ktor.network.sockets.aSocket
import io.ktor.network.sockets.openReadChannel
import io.ktor.network.sockets.openWriteChannel
import io.ktor.utils.io.readByteArray
import io.ktor.utils.io.readLine
import io.ktor.utils.io.writeByteArray
import io.ktor.utils.io.writeStringUtf8
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * Signs in with each platform's own HTTP client, to a camera on this machine: platforms differ in
 * how they pass on a 401's headers, and in what they do about one themselves.
 */
class SignInTest {
    private class Request(val target: String, val authorization: String?, val body: String) {
        val scheme = authorization?.substringBefore(' ')
    }

    private val http = CameraHttpDataSource(AuthenticatedHttpClients(DataProviders.provideHttpClient()))
    private val digest = HttpDigest("viewer", "secret")
    private val received = mutableListOf<Request>()

    /** What Vigil sent: URLSession sends a request again, as it was, before it passes on a 401. */
    private val requests get() = received.distinctBy { it.authorization to it.body }

    @Test
    fun signsInWithDigestThoughBasicComesFirst() = toACamera({ listOf(BASIC, digest.challenge()) }) { address ->
        assertEquals(200, http.request(HttpMethod.Get, "$address/still?channel=1", VIEWER).status)
        assertEquals(listOf(null, "Digest"), requests.map { it.scheme })
        assertEquals("/still?channel=1", requests.last().target)
    }

    @Test
    fun signsInWithBasicWhereNothingElseIsOffered() = toACamera({ listOf(BASIC) }) { address ->
        assertEquals(200, http.request(HttpMethod.Get, "$address/still", VIEWER).status)
        assertEquals(listOf(null, "Basic"), requests.map { it.scheme })
    }

    @Test
    fun sendsTheBodyAgainWithTheSignIn() = toACamera({ listOf("$BASIC, ${digest.challenge()}") }) { address ->
        assertEquals(200, http.request(HttpMethod.Post, "$address/onvif", VIEWER, TextContent("<Envelope/>", ContentType.Application.Xml)).status)
        assertEquals(listOf(null to "<Envelope/>", "Digest" to "<Envelope/>"), requests.map { it.scheme to it.body })
    }

    @Test
    fun signsEachRequestWithTheNonceItWasJustGiven() = toACamera({ listOf(digest.challenge()) }) { address ->
        repeat(3) { assertEquals(200, http.request(HttpMethod.Get, "$address/still", VIEWER).status) }
        assertEquals(3, requests.mapNotNull { it.authorization?.substringAfter("nonce=\"")?.substringBefore('"') }.distinct().size)
    }

    @Test
    fun playsAStreamItSignedInTo() = toACamera({ listOf(BASIC, digest.challenge()) }) { address ->
        assertContentEquals(JPEG, http.mjpegFrames("$address/video", VIEWER).flowOn(platformIoDispatcher).first())
        assertEquals(listOf(null, "Digest"), requests.map { it.scheme })
    }

    @Test
    fun neverFollowsARefusedDigestWithBasic() = toACamera({ listOf(digest.challenge()) }) { address ->
        assertEquals(401, http.request(HttpMethod.Get, "$address/still", Credentials("viewer", "typo")).status)
        assertEquals(listOf(null, "Digest"), requests.map { it.scheme })
    }

    /** Runs [test] against a camera that answers with a picture once signed in to, and with [challenges] until then. */
    private fun toACamera(challenges: () -> List<String>, test: suspend (address: String) -> Unit) = runBlocking {
        SelectorManager(Dispatchers.Default).use { selector ->
            aSocket(selector).tcp().bind("127.0.0.1", 0).use { camera ->
                launch {
                    while (true) {
                        val connection = camera.accept()
                        launch { connection.use { answer(it, challenges) } }
                    }
                }
                withTimeout(20.seconds) { test("http://127.0.0.1:${(camera.localAddress as InetSocketAddress).port}") }
                coroutineContext.cancelChildren()
            }
        }
    }

    /** One request a connection, as the simplest cameras take them. */
    private suspend fun answer(connection: Socket, challenges: () -> List<String>) {
        val input = connection.openReadChannel()
        val output = connection.openWriteChannel(autoFlush = true)
        val (method, target) = input.readLine()?.split(' ') ?: return
        val headers = buildMap {
            while (true) {
                val line = input.readLine().orEmpty().ifEmpty { break }
                put(line.substringBefore(':').lowercase(), line.substringAfter(':').trim())
            }
        }
        val authorization = headers["authorization"]
        received += Request(target, authorization, input.readByteArray(headers["content-length"]?.toInt() ?: 0).decodeToString())
        val asked = challenges()
        if (digest.check(method, authorization) == true || BASIC in asked && authorization == SIGNED_BASIC) {
            output.writeStringUtf8("HTTP/1.1 200 OK\r\nContent-Length: ${JPEG.size}\r\nConnection: close\r\n\r\n")
            output.writeByteArray(JPEG)
        } else {
            val offers = asked.joinToString("") { "WWW-Authenticate: $it\r\n" }
            output.writeStringUtf8("HTTP/1.1 401 Unauthorized\r\n${offers}Content-Length: 0\r\nConnection: close\r\n\r\n")
        }
        output.flushAndClose()
    }

    private companion object {
        const val BASIC = "Basic realm=\"cam\""
        const val SIGNED_BASIC = "Basic dmlld2VyOnNlY3JldA=="
        val VIEWER = Credentials("viewer", "secret")
        val JPEG = byteArrayOf(-1, -40, 1, -1, -39)
    }
}
