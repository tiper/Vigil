package io.github.tiper.vigil.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CryptoTest {
    @Test
    fun sha256() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Sha256.hash(ByteArray(0)).hex())
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Sha256.hash("abc".encodeToByteArray()).hex())
        assertEquals(
            "248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1",
            Sha256.hash("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq".encodeToByteArray()).hex(),
        )
    }

    @Test
    fun hmacRfc4231() {
        val key = ByteArray(20) { 0x0b }
        assertEquals("b0344c61d8db38535ca8afceaf0bf12b881dc200c9833da726e9376c2e32cff7", Sha256.hmac(key, "Hi There".encodeToByteArray()).hex())
    }

    @Test
    fun pbkdf2() {
        // RFC 7914 §11.
        assertEquals(
            "55ac046e56e3089fec1691c22544b605f94185216dde0465e68b9d57c20dacbc",
            Sha256.pbkdf2("passwd".encodeToByteArray(), "salt".encodeToByteArray(), 1).hex(),
        )
        assertEquals(
            "4ddcd8f60b98be21830cee5ef22701f9641a4418d04c0414aeff08876b34ab56",
            Sha256.pbkdf2("Password".encodeToByteArray(), "NaCl".encodeToByteArray(), 80000).hex(),
        )
    }

    @Test
    fun chachaPolyRfc8439() {
        val key = "808182838485868788898a8b8c8d8e8f909192939495969798999a9b9c9d9e9f".unhex()
        val nonce = "070000004041424344454647".unhex()
        val aad = "50515253c0c1c2c3c4c5c6c7".unhex()
        val plaintext = (
            "Ladies and Gentlemen of the class of '99: If I could offer you only one tip for the future, sunscreen would be it."
            ).encodeToByteArray()
        val sealed = ChaChaPoly.seal(key, nonce, plaintext, aad)
        assertEquals(
            "d31a8d34648e60db7b86afbc53ef7ec2a4aded51296e08fea9e2b5a736ee62d63dbea45e8ca9671282fafb69da92728b1a71de0a9e060b2905d6a5b67ecd3b3692ddbd7f2d778b8c9803aee328091b58fab324e4fad675945585808b4831d7bc3ff4def08e4b7a9de576d26586cec64b6116" +
                "1ae10b594f09e26a7e902ecbd0600691",
            sealed.hex(),
        )
        assertEquals(plaintext.decodeToString(), ChaChaPoly.open(key, nonce, sealed, aad)!!.decodeToString())
        sealed[3] = (sealed[3].toInt() xor 1).toByte()
        assertNull(ChaChaPoly.open(key, nonce, sealed, aad))
    }

    private fun ByteArray.hex() = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    private fun String.unhex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}
