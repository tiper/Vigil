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
import io.ktor.utils.io.writeFully
import io.ktor.utils.io.writer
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

    @Test
    fun keepsThePasswordOutOfSightWhereverDigestIsOffered() = runTest {
        val digest = """Digest realm="cam", nonce="n", qop="auth""""
        val basic = """Basic realm="cam""""
        for (challenges in listOf(listOf(basic, digest), listOf(digest, basic), listOf("$basic, $digest"), listOf("$digest, $basic"))) {
            assertEquals(listOf(null, "Digest"), schemesSentTo(challenges), "$challenges")
        }
    }

    @Test
    fun aRefusedSignInIsSentOnce() = runTest {
        // Another try could lock the account, and Basic would show the password to a camera that never asked for it.
        val digest = """Digest realm="cam", nonce="n", qop="auth""""
        assertEquals(listOf(null, "Digest"), schemesSentTo(listOf(digest)))
        assertEquals(listOf(null, "Digest"), schemesSentTo(listOf("$digest, stale=true")))
        assertEquals(listOf(null, "Basic"), schemesSentTo(listOf("""Basic realm="cam"""")))
        assertEquals(listOf<String?>(null), schemesSentTo(listOf("""Bearer realm="cam"""")))
        assertEquals(listOf<String?>(null), schemesSentTo(emptyList()))
    }

    /** The scheme of each request's sign-in, `null` for none, to a camera that asks with [challenges] and lets nobody in. */
    private suspend fun schemesSentTo(challenges: List<String>): List<String?> {
        val sent = mutableListOf<String?>()
        val camera = http { request ->
            sent += request.headers[HttpHeaders.Authorization]?.substringBefore(' ')
            respond("", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.WWWAuthenticate, challenges))
        }
        assertEquals(401, camera.request(HttpMethod.Get, STILL, Credentials("viewer", "secret")).status)
        return sent
    }

    @Test
    fun signsInAgainAfterARedirect() = runTest {
        val seen = mutableListOf<Pair<String, String?>>()
        val camera = http { request ->
            val signedFor = request.headers[HttpHeaders.Authorization]?.substringAfter("uri=\"")?.substringBefore('"')
            seen += request.url.encodedPathAndQuery to signedFor
            when {
                signedFor == null -> respond("", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.WWWAuthenticate, """Digest realm="cam", nonce="n""""))
                request.url.encodedPath == "/snapshot.jpg" -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "/still.jpg?a=1"))
                else -> respond(JPEG)
            }
        }
        assertContentEquals(JPEG, camera.snapshot(STILL, Credentials("viewer", "secret")))
        assertEquals(listOf("/snapshot.jpg", "/still.jpg?a=1").flatMap { listOf(it to null, it to it) }, seen)
    }

    @Test
    fun neverSignsInWhereTheCameraSendsItElsewhere() = runTest {
        for (challenge in listOf("""Basic realm="cam"""", """Digest realm="cam", nonce="n"""")) {
            // Another port or HTTPS is still the camera; another host may be anyone's.
            for ((target, isCamera) in listOf("http://10.0.0.5/still" to true, "https://10.0.0.5/still" to true, "http://192.0.2.66:8556/still" to false)) {
                val signedIn = mutableListOf<String>()
                val camera = http { request ->
                    if (request.headers[HttpHeaders.Authorization] != null) signedIn += request.url.toString()
                    when {
                        request.url.toString() == STILL -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, target))
                        request.headers[HttpHeaders.Authorization] == null -> respond("", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.WWWAuthenticate, challenge))
                        else -> respond(JPEG)
                    }
                }
                val status = camera.request(HttpMethod.Get, STILL, Credentials("viewer", "secret")).status
                assertEquals(if (isCamera) 200 to listOf(target) else 401 to emptyList(), status to signedIn, "$challenge, $target")
            }
        }
    }

    @Test
    fun aRedirectMaySpellTheCamerasNameItsOwnWay() = runTest {
        val camera = http { request ->
            when {
                request.url.encodedPath == "/snapshot.jpg" -> respond("", HttpStatusCode.Found, headersOf(HttpHeaders.Location, "http://camera.local/still"))
                request.headers[HttpHeaders.Authorization] == null -> respond("", HttpStatusCode.Unauthorized, headersOf(HttpHeaders.WWWAuthenticate, """Basic realm="cam""""))
                else -> respond(JPEG)
            }
        }
        assertContentEquals(JPEG, camera.snapshot("http://Camera.local/snapshot.jpg", Credentials("viewer", "secret")))
    }

    @Test
    fun stopsReadingAnAnswerThatWouldNeverEnd() = runTest {
        // A camera that sends more than any picture or reply needs would otherwise fill the memory.
        var sent = 0
        val endless = http {
            val body = backgroundScope.writer {
                while (true) {
                    channel.writeFully(ByteArray(CHUNK))
                    sent += CHUNK
                }
            }
            respond(body.channel)
        }
        assertFailsWith<CameraReplyTooLargeException> { endless.snapshot(STILL, null) }
        assertTrue(sent < 16 * 1024 * 1024)
        assertFailsWith<CameraReplyTooLargeException> { endless.request(HttpMethod.Post, URL, null) }
    }

    @Test
    fun takesTheLargestPicturesCamerasSend() = runTest {
        val picture = ByteArray(6 * 1024 * 1024)
        assertEquals(picture.size, http { respond(picture) }.snapshot(STILL, null).size)
    }

    private companion object {
        const val URL = "http://10.0.0.5/video"
        const val STILL = "http://10.0.0.5:8556/snapshot.jpg"
        const val CHUNK = 64 * 1024
        val JPEG = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)
    }
}
