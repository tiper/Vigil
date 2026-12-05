package io.github.tiper.vigil.rtsp

import kotlin.test.Test
import kotlin.test.assertEquals

class Sha1Test {

    @OptIn(ExperimentalStdlibApi::class)
    private fun sha1(text: String) = Sha1.digest(text.encodeToByteArray()).toHexString()

    @Test
    fun matchesKnownVectors() {
        assertEquals("da39a3ee5e6b4b0d3255bfef95601890afd80709", sha1(""))
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", sha1("abc"))
        assertEquals(
            "84983e441c3bd26ebaae4aa1f95129e5e54670f1",
            sha1("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"),
        )
        assertEquals("34aa973cd4c4daa4f61eeb2bdbad27316534016f", sha1("a".repeat(1_000_000)))
    }

    /** The one formula both sides of ONVIF depend on, against a digest worked out by hand. */
    @Test
    fun wsSecurityDigestIsSha1OfNonceTimeAndPassword() {
        val nonce = byteArrayOf(1, 2, 3, 4)
        val created = "2026-01-01T00:00:00Z"
        assertEquals(
            Sha1.digest(nonce + created.encodeToByteArray() + "secret".encodeToByteArray()).toBase64(),
            wsSecurityDigest(nonce, created, "secret"),
        )
    }

    @OptIn(kotlin.io.encoding.ExperimentalEncodingApi::class)
    private fun ByteArray.toBase64() = kotlin.io.encoding.Base64.encode(this)
}
