package io.github.tiper.vigil.data.remote

import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.rtsp.server.HttpDigest
import io.ktor.client.HttpClient
import io.ktor.client.plugins.auth.Auth
import io.ktor.client.request.get
import io.ktor.client.statement.readRawBytes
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
        val phone = http { request ->
            when (signIn.check(request.method.value, request.headers[HttpHeaders.Authorization])) {
                true -> respond(JPEG, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/jpeg"))
                else -> respond("", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.WWWAuthenticate, signIn.challenge()))
            }
        }
        assertContentEquals(JPEG, phone.snapshot(STILL, Credentials("viewer", "secret")))
        assertEquals(401, assertFailsWith<CameraHttpException> { phone.snapshot(STILL, Credentials("viewer", "wrong")) }.status)
        assertEquals(401, assertFailsWith<CameraHttpException> { phone.snapshot(STILL, null) }.status)
    }

    @Test
    fun vigilsOwnDigestSignsWhereKtorsCannot() = runTest {
        // Apple's platforms give ktor no MD5; there this provider signs instead. It's tried
        // everywhere, so a phone camera's stills are known to open from any of Vigil's viewers.
        val signIn = HttpDigest("viewer", "secret")
        var seen: String? = null
        val engine = MockEngine { request ->
            seen = request.url.encodedPathAndQuery
            when (signIn.check(request.method.value, request.headers[HttpHeaders.Authorization])) {
                true -> respond(JPEG, HttpStatusCode.OK, headersOf(HttpHeaders.ContentType, "image/jpeg"))
                else -> respond("", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.WWWAuthenticate, signIn.challenge()))
            }
        }
        fun client(password: String) = HttpClient(engine) {
            install(Auth) { providers += PortableDigestProvider(Credentials("viewer", password)) }
        }
        val good = client("secret").get("$STILL?t=1")
        assertEquals(HttpStatusCode.OK, good.status)
        assertContentEquals(JPEG, good.readRawBytes())
        assertEquals("/snapshot.jpg?t=1", seen)
        assertEquals(HttpStatusCode.Unauthorized, client("wrong").get(STILL).status)
    }

    private companion object {
        const val URL = "http://10.0.0.5/video"
        const val STILL = "http://10.0.0.5:8556/snapshot.jpg"
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)
    }
}
