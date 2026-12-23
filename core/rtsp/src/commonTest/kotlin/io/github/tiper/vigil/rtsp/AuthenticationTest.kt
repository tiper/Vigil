package io.github.tiper.vigil.rtsp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

class AuthenticationTest {
    @Test
    fun md5MatchesKnownDigests() {
        assertEquals("d41d8cd98f00b204e9800998ecf8427e", Md5.hex(""))
        assertEquals("9e107d9d372bb6826bd81d3542a419d6", Md5.hex("The quick brown fox jumps over the lazy dog"))
        // Longer than one 64-byte block.
        assertEquals("57edf4a22be3c955ac49da2e2107b67a", Md5.hex("1234567890".repeat(8)))
    }

    @Test
    fun digestMatchesTheRfc2617Example() {
        val challenge = """Digest realm="testrealm@host.com", qop="auth,auth-int", """ +
            """nonce="dcd98b7102dd2f0e8b11d0f600bfb0c093", opaque="5ccc069c403ebaf9f0171e9517f40e41""""
        val authenticator = Authenticator.forChallenges(listOf(challenge), "Mufasa", "Circle Of Life") { "0a4f113b" }!!
        val header = authenticator.authorization("GET", "/dir/index.html")
        assertTrue("""response="6629fae49393a05397450978507c4ef1"""" in header, header)
        assertTrue("nc=00000001" in header && "qop=auth," in header && """opaque="5ccc069c403ebaf9f0171e9517f40e41"""" in header)
    }

    @Test
    fun prefersDigestAndFallsBackToBasic() {
        val both = listOf("""Basic realm="cam"""", """Digest realm="cam", nonce="n"""")
        assertTrue(Authenticator.forChallenges(both, "u", "p")!!.authorization("DESCRIBE", "rtsp://x/").startsWith("Digest"))
        assertEquals("Basic dTpw", Authenticator.forChallenges(listOf("""Basic realm="cam""""), "u", "p")!!.authorization("DESCRIBE", "rtsp://x/"))
        assertNull(Authenticator.forChallenges(listOf("Negotiate"), "u", "p"))
        assertNull(httpAuthorization(listOf("""Basic realm="cam""""), "u", "p", "GET", "/", basic = false))
        assertTrue(httpAuthorization(both, "u", "p", "GET", "/", basic = false)!!.startsWith("Digest"))
    }

    /** The example RFC 7616 gives for both algorithms, whose challenges differ in nothing else. */
    private fun rfc7616(algorithm: String) = """Digest realm="http-auth@example.org", qop="auth, auth-int", algorithm=$algorithm, """ +
        """nonce="7ypf/xlj9XXwfDPEoM4URrv/xwf94BcCAzFZH4GiTo0v", opaque="FQhe/qaU925kfnzjCev0ciny7QMkPqMAFRtzCUYo5tdS""""

    private fun signed(vararg challenges: String) =
        Authenticator.forChallenges(challenges.toList(), "Mufasa", "Circle of Life") { "f2/wE4q74E6zIJEtWaHKaf5wv/H5QzzpXusqGemxURZJ" }
            ?.authorization("GET", "/dir/index.html")

    @Test
    fun digestMatchesTheRfc7616ExampleInEitherAlgorithm() {
        val md5 = signed(rfc7616("MD5"))!!
        assertTrue("""response="8ca523f5e9506fed4657c9700eebdbec"""" in md5, md5)
        val sha256 = signed(rfc7616("SHA-256"))!!
        assertTrue("""response="753927fa0e85d155564e2e272a28d1802ca10daf4496794697cf8db5856cb6c1"""" in sha256, sha256)
        assertTrue("algorithm=SHA-256" in sha256, sha256)
    }

    @Test
    fun signsWithAnAlgorithmItKnowsWhicheverComesFirst() {
        val unknown = rfc7616("SHA-512-256")
        assertEquals(signed(rfc7616("MD5")), signed(unknown, rfc7616("MD5")))
        assertNull(signed(unknown))
        assertFalse(isSupportedDigest(unknown))
        assertTrue(isSupportedDigest(rfc7616("SHA-256-sess")))
        assertTrue(isSupportedDigest("""Digest realm="cam", nonce="n""""))
        assertFalse(isSupportedDigest("""Basic realm="cam""""))
        assertEquals("Basic TXVmYXNhOkNpcmNsZSBvZiBMaWZl", signed(unknown, """Basic realm="cam""""))
    }

    @Test
    fun leavesADigestThatOnlyTakesTheBodySignedForAnotherWayIn() {
        val bodyOnly = """Digest realm="cam", nonce="n", qop="auth-int""""
        assertNull(signed(bodyOnly))
        assertFalse(isSupportedDigest(bodyOnly))
        assertEquals("Basic TXVmYXNhOkNpcmNsZSBvZiBMaWZl", signed(bodyOnly, """Basic realm="cam""""))
        assertNull(httpAuthorization(listOf(bodyOnly, """Basic realm="cam""""), "Mufasa", "Circle of Life", "POST", "/", basic = false))
    }

    @Test
    fun takesAnEmptyProtectionForNone() {
        val none = signed("""Digest realm="cam", nonce="n"""")!!
        assertEquals(none, signed("""Digest realm="cam", nonce="n", qop=" """"))
        assertEquals(none, signed("""Digest realm="cam", nonce="n", qop="""""))
        assertTrue(isSupportedDigest("""Digest realm="cam", nonce="n", qop="""""))
    }

    @Test
    fun readsChallengesThatShareAHeader() {
        assertEquals(signed(rfc7616("MD5")), signed("""Basic realm="cam", """ + rfc7616("MD5")))
        assertEquals(signed(rfc7616("MD5")), signed(rfc7616("MD5") + """, Basic realm="cam""""))
        assertEquals(signed(rfc7616("SHA-256")), signed(rfc7616("SHA-256") + ", " + rfc7616("MD5")))
    }

    @Test
    fun aSessionAlgorithmMixesInTheNonces() {
        // RFC 7616's A1 for "-sess": H(user:realm:password):nonce:cnonce.
        val cnonce = "f2/wE4q74E6zIJEtWaHKaf5wv/H5QzzpXusqGemxURZJ"
        val nonce = "7ypf/xlj9XXwfDPEoM4URrv/xwf94BcCAzFZH4GiTo0v"
        val ha1 = Md5.hex(Md5.hex("Mufasa:http-auth@example.org:Circle of Life") + ":$nonce:$cnonce")
        val response = Md5.hex("$ha1:$nonce:00000001:$cnonce:auth:${Md5.hex("GET:/dir/index.html")}")
        val header = signed(rfc7616("MD5-sess"))!!
        assertTrue("""response="$response"""" in header, header)
    }

    @Test
    fun aUserNameWithQuotesStaysOneValue() {
        val header = Authenticator.forChallenges(listOf("""Digest realm="cam", nonce="n""""), """a"b\c""", "p")!!.authorization("DESCRIBE", "rtsp://x/")
        assertTrue("""username="a\"b\\c", realm="cam"""" in header, header)
        assertTrue(Md5.hex("""${Md5.hex("""a"b\c:cam:p""")}:n:${Md5.hex("DESCRIBE:rtsp://x/")}""") in header, header)
    }

    @Test
    fun aLongWordInAHeaderIsReadQuickly() {
        // A word with no "=" after it was tried from each of its letters in turn: minutes, for this one.
        val start = TimeSource.Monotonic.markNow()
        assertEquals(mapOf("realm" to "cam"), Authenticator.parameters("a".repeat(100_000) + " realm=cam"))
        assertTrue(start.elapsedNow() < 5.seconds, "took ${start.elapsedNow()}")
    }
}
