package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.otherNetwork
import io.github.tiper.vigil.domain.model.privateNetwork
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class OtherNetworkTest {
    @Test
    fun aCameraOnAPrivateNetworkTheDeviceIsNotOnIsOnAnotherNetwork() {
        assertEquals("192.168.1.x", otherNetwork("192.168.1.104", listOf("10.20.30.20/24")))
        assertEquals("10.20.30.x", otherNetwork("10.20.30.5", listOf("192.168.1.20/24", "172.16.4.2/16")))
        assertEquals("172.20.3.x", otherNetwork("172.20.3.9", listOf("10.20.30.20/24")))
    }

    @Test
    fun aCameraOnOneOfTheDevicesNetworksIsNot() {
        assertNull(otherNetwork("10.20.30.5", listOf("10.20.30.20/24")))
        assertNull(otherNetwork("192.168.1.104", listOf("10.8.0.2/24", "192.168.1.33/24")))
    }

    @Test
    fun theDevicesOwnPrefixDecidesHowFarItsNetworkReaches() {
        assertNull(otherNetwork("10.20.30.5", listOf("10.0.2.15/8")))
        assertNull(otherNetwork("192.168.3.7", listOf("192.168.0.2/22")))
        assertEquals("10.20.30.x", otherNetwork("10.20.30.5", listOf("10.0.2.15/24")))
        assertEquals("192.168.4.x", otherNetwork("192.168.4.7", listOf("192.168.0.2/22")))
        assertEquals("10.20.30.x", otherNetwork("10.20.30.5", listOf("10.20.30.6/32")))
    }

    @Test
    fun aPublicAddressOrANameSaysNothing() {
        assertNull(otherNetwork("8.8.8.8", listOf("10.20.30.20/24")))
        assertNull(otherNetwork("172.32.0.1", listOf("10.20.30.20/24")))
        assertNull(otherNetwork("127.0.0.1", listOf("10.20.30.20/24")))
        assertNull(otherNetwork("camera.local", listOf("10.20.30.20/24")))
        assertNull(otherNetwork("fd00::5", listOf("10.20.30.20/24")))
        assertNull(otherNetwork("192.168.1.999", listOf("10.20.30.20/24")))
    }

    @Test
    fun aDeviceWhoseAddressesAreNotKnownSaysNothing() {
        assertNull(otherNetwork("192.168.1.104", emptyList()))
        assertNull(otherNetwork("192.168.1.104", listOf("fe80::1/64", "nonsense")))
    }

    @Test
    fun aPrivateNetworkHasTheSameNameWhereverTheDeviceIs() {
        assertEquals("192.168.1.x", privateNetwork("rtsp://admin:secret@192.168.1.104:554/live"))
        assertNull(privateNetwork("rtsp://203.0.113.9/live"))
        assertNull(privateNetwork("http://camera.local/video"))
    }

    @Test
    fun theHostIsTakenFromAWholeAddress() {
        assertEquals("192.168.1.x", otherNetwork("rtsp://admin:secret@192.168.1.104:554/live", listOf("10.20.30.20/24")))
        assertNull(otherNetwork("http://10.20.30.5:8080/video", listOf("10.20.30.20/24")))
    }
}
