package io.github.tiper.vigil.data.network

import kotlin.test.Test
import kotlin.test.assertEquals

class LocalNetworksTest {
    @Test
    fun wifiCableAndHotspotNeighboursAreAsked() {
        // Android, then Linux, macOS and Windows.
        for (name in listOf("wlan0", "eth0", "swlan0", "ap0", "wlp3s0", "enp4s0", "br0", "en0", "bridge100", "wireless_32768", "ethernet_32769")) {
            assertEquals(listOf("192.0.2.20/24"), listOf(InterfaceAddress(name, "192.0.2.20/24")).onLocalNetworks(), name)
        }
    }

    @Test
    fun strangersOnMobileDataAndOnVpnsAreNot() {
        for (name in listOf("rmnet_data0", "ccmni1", "seth_lte0", "pdp_ip0", "wwan0", "ppp0", "tun1", "utun4", "wg0", "ipsec0", "tailscale0", "docker0", "iftype53_32768", "")) {
            assertEquals(emptyList(), listOf(InterfaceAddress(name, "198.51.100.7/24")).onLocalNetworks(), name)
        }
    }

    @Test
    fun onlyWifiIsAskedWhenMobileDataAndAVpnAreUpToo() {
        val addresses = listOf(
            InterfaceAddress("rmnet_data0", "198.51.100.7/29"),
            InterfaceAddress("wlan0", "192.0.2.20/24"),
            InterfaceAddress("tun1", "203.0.113.2/24"),
        )
        assertEquals(listOf("192.0.2.20/24"), addresses.onLocalNetworks())
    }
}
