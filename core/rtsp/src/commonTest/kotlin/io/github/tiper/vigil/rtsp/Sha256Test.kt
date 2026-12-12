package io.github.tiper.vigil.rtsp

import kotlin.test.Test
import kotlin.test.assertEquals

class Sha256Test {
    @OptIn(ExperimentalStdlibApi::class)
    private fun sha256(text: String) = Sha256.digest(text.encodeToByteArray()).toHexString()

    @Test
    fun matchesKnownVectors() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", sha256(""))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha256("abc"))
        // Two 64-byte blocks.
        assertEquals("248d6a61d20638b8e5c026930c3e6039a33ce45964ff2167f6ecedd419db06c1", sha256("abcdbcdecdefdefgefghfghighijhijkijkljklmklmnlmnomnopnopq"))
    }
}
