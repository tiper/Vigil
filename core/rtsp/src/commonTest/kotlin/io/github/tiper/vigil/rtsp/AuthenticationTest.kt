package io.github.tiper.vigil.rtsp

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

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
    }
}
