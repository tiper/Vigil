package io.github.tiper.vigil.data.remote

import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.rtsp.server.HttpDigest
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandler
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.respondError
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.test.runTest

class CameraHttpDataSourceTest {
    /** What a browser's fetch fails with: not an [Exception]. */
    private class BrowserError : Throwable("Failed to fetch")

    private fun http(handler: MockRequestHandler) = CameraHttpDataSource(AuthenticatedHttpClients(HttpClient(MockEngine(handler))))

    private val unreachable = http { throw BrowserError() }

    @Test
    fun aFetchThatFailsIsAnExceptionHoweverTheCameraWasAsked() = runTest {
        assertFailsWith<CameraUnreachableException> { unreachable.mjpegFrames(URL, null).collect() }
        assertFailsWith<CameraUnreachableException> { unreachable.snapshot(URL, null) }
        assertFailsWith<CameraUnreachableException> { unreachable.request(HttpMethod.Get, URL, null) }
    }

    @Test
    fun theFailureDoesNotRepeatTheAddress() = runTest {
        val failure = assertFailsWith<CameraUnreachableException> { unreachable.request(HttpMethod.Get, "$URL?pwd=secret", null) }
        assertFalse("secret" in failure.message.orEmpty())
    }

    @Test
    fun anAnswerIsNoFailure() = runTest {
        val refused = http { respondError(HttpStatusCode.Forbidden, "no") }
        assertEquals(403, assertFailsWith<CameraHttpException> { refused.snapshot(URL, null) }.status)
        assertEquals(403, refused.request(HttpMethod.Get, URL, null).status)
        assertTrue(http { respond("ok") }.request(HttpMethod.Get, URL, null).isSuccess)
    }

    @Test
    fun fetchesAStillFromAPhoneCameraThatAsksForDigest() = runTest {
        // What a phone running Vigil as a camera does with a request for its snapshot.
        val signIn = HttpDigest("viewer", "secret")
        var seen: String? = null
        val phone = http { request ->
            seen = request.url.encodedPathAndQuery
            when (signIn.check(request.method.value, request.headers[HttpHeaders.Authorization])) {
                true -> respond(JPEG, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/jpeg"))
                else -> respond("", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.WWWAuthenticate, signIn.challenge()))
            }
        }
        assertContentEquals(JPEG, phone.snapshot("$STILL?t=1", Credentials("viewer", "secret")))
        assertEquals("/snapshot.jpg?t=1", seen)
        assertEquals(401, assertFailsWith<CameraHttpException> { phone.snapshot(STILL, Credentials("viewer", "wrong")) }.status)
        assertEquals(401, assertFailsWith<CameraHttpException> { phone.snapshot(STILL, null) }.status)
    }

    @Test
    fun signsInWhicheverDigestTheCameraAsksFor() = runTest {
        suspend fun signIn(vararg challenges: String): String {
            var sent = ""
            http { request ->
                sent = request.headers[HttpHeaders.Authorization].orEmpty()
                if (sent.isEmpty()) respond("", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.WWWAuthenticate, challenges.toList())) else respond(JPEG)
            }.snapshot(STILL, Credentials("viewer", "secret"))
            return sent
        }
        val md5 = """Digest realm="cam", nonce="n", qop="auth", algorithm=MD5"""
        val sha256 = """Digest realm="cam", nonce="n", qop="auth", algorithm=SHA-256"""
        assertTrue("SHA-256" in signIn(sha256))
        assertTrue("SHA-256" in signIn(sha256, md5))
        assertTrue(signIn("""Digest realm="cam", nonce="n", qop="auth", algorithm=SHA-512-256""", md5).let { it.startsWith("Digest") && "SHA" !in it })
        assertTrue(signIn("""Basic realm="cam"""").startsWith("Basic"))
    }

    private companion object {
        const val URL = "http://10.0.0.5/video"
        const val STILL = "http://10.0.0.5:8556/snapshot.jpg"
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)
    }
}
