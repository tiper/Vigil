package io.github.tiper.vigil.rtsp.server

import io.github.tiper.vigil.rtsp.Authenticator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

class HttpDigestTest {
    private val time = TestTimeSource()
    private var nonces = 0
    private val digest = HttpDigest("viewer", "secret", nonce = { "nonce${++nonces}" }, time = time)

    /** Signs a GET of the snapshot the way Vigil's own RTSP client signs, which is any Digest client. */
    private fun signed(challenge: String, username: String = "viewer", password: String = "secret", method: String = "GET") =
        Authenticator.forChallenges(listOf(challenge), username, password)!!.authorization(method, "/snapshot.jpg")

    @Test
    fun asksForDigestWithANonce() {
        val challenge = digest.challenge()
        assertTrue(challenge.startsWith("Digest "), challenge)
        assertTrue("""realm="Vigil"""" in challenge, challenge)
        assertTrue("""qop="auth"""" in challenge, challenge)
        assertTrue("""nonce="nonce1"""" in challenge, challenge)
    }

    @Test
    fun letsInTheRightUserAndPassword() {
        assertEquals(true, digest.check("GET", signed(digest.challenge())))
    }

    @Test
    fun letsInAClientThatDoesNotUseQop() {
        val challenge = digest.challenge().replace(""", qop="auth"""", "")
        val header = signed(challenge)
        assertFalse("qop=" in header, header)
        assertEquals(true, digest.check("GET", header))
    }

    @Test
    fun turnsAwayTheWrongPasswordOrUser() {
        assertEquals(false, digest.check("GET", signed(digest.challenge(), password = "wrong")))
        assertEquals(false, digest.check("GET", signed(digest.challenge(), username = "someone")))
    }

    @Test
    fun theDigestCoversTheMethod() {
        assertEquals(false, digest.check("GET", signed(digest.challenge(), method = "POST")))
    }

    @Test
    fun withoutASignInItAsks() {
        assertNull(digest.check("GET", null))
        assertNull(digest.check("GET", "Basic dmlld2VyOnNlY3JldA=="))
        assertNull(digest.check("GET", "Digest username=\"viewer\""))
    }

    @Test
    fun aNonceItNeverGaveIsAskedAgain() {
        digest.challenge()
        val forged = signed("""Digest realm="Vigil", qop="auth", nonce="made-up"""")
        assertNull(digest.check("GET", forged))
    }

    @Test
    fun aNonceLastsLongEnoughForAPollingRecorderButNotForever() {
        val challenge = digest.challenge()
        time += 9.minutes
        assertEquals(true, digest.check("GET", signed(challenge)))
        time += 2.minutes
        assertNull(digest.check("GET", signed(challenge)))
    }

    @Test
    fun anOlderNonceStillWorksWhileOthersAreHandedOut() {
        val first = digest.challenge()
        repeat(10) { digest.challenge() }
        assertEquals(true, digest.check("GET", signed(first)))
    }
}
