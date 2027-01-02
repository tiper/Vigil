package io.github.tiper.vigil.android.devicecamera

import kotlin.test.Test
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class NonceTest {
    @Test
    fun isSixteenBytesInHex() {
        assertTrue(Regex("[0-9a-f]{32}").matches(randomNonce()))
    }

    @Test
    fun isFreshEachTime() {
        assertNotEquals(randomNonce(), randomNonce())
    }
}
