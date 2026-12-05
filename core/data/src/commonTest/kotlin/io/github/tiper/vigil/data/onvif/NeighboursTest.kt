package io.github.tiper.vigil.data.onvif

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class NeighboursTest {
    @Test
    fun everyOtherAddressOnTheNetworkIsAsked() {
        val asked = neighbours(listOf("192.0.2.137/24"))
        assertEquals(253, asked.size)
        assertEquals("192.0.2.1", asked.first())
        assertEquals("192.0.2.254", asked.last())
        assertTrue("192.0.2.137" !in asked && "192.0.2.0" !in asked && "192.0.2.255" !in asked)
    }

    @Test
    fun aVpnsOwnAddressAndAHugeNetworkAreLeftOut() {
        assertEquals(emptyList(), neighbours(listOf("198.51.100.2/32", "172.16.0.5/12", "fe80::1/64")))
    }

    @Test
    fun aSmallNetworkIsAskedWhole() {
        assertEquals(listOf("192.168.4.1", "192.168.4.3", "192.168.4.4", "192.168.4.5", "192.168.4.6"), neighbours(listOf("192.168.4.2/29")))
    }
}
