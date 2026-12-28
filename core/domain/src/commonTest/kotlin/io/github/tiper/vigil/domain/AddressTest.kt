package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.DiscoveredDevice
import io.github.tiper.vigil.domain.model.hostAndPort
import io.github.tiper.vigil.domain.model.isSecure
import io.github.tiper.vigil.domain.model.nameWithoutSignIn
import io.github.tiper.vigil.domain.model.scheme
import io.github.tiper.vigil.domain.model.signIn
import io.github.tiper.vigil.domain.model.urlHost
import io.github.tiper.vigil.domain.model.webUrl
import kotlin.test.Test
import kotlin.test.assertEquals

class AddressTest {
    @Test
    fun readsHostAndPort() {
        assertEquals("192.168.1.20" to null, hostAndPort(" 192.168.1.20 "))
        assertEquals("192.168.1.20" to 8000, hostAndPort("http://192.168.1.20:8000/onvif"))
        assertEquals("cam.local" to 554, hostAndPort("rtsp://u:p@cam.local:554/x"))
        assertEquals("fe80::1" to 554, hostAndPort("[fe80::1]:554"))
    }

    @Test
    fun aPasswordPastedWithAnAtSignIsNotTheHost() {
        assertEquals("192.0.2.20" to 554, hostAndPort("rtsp://admin:p@ss@192.0.2.20:554/live"))
        assertEquals(Credentials("admin", "p@ss"), signIn("rtsp://admin:p@ss@192.0.2.20:554/live"))
    }

    @Test
    fun theHostEndsAtAQuery() {
        assertEquals("192.0.2.5" to null, hostAndPort("http://192.0.2.5?user=admin&pwd=hunter22"))
        assertEquals("192.0.2.5" to 554, hostAndPort("rtsp://192.0.2.5:554?inst=1"))
        assertEquals("192.0.2.5" to 554, hostAndPort("rtsp://admin:hunter22@192.0.2.5:554?inst=1"))
        assertEquals("192.0.2.5" to 8080, hostAndPort("http://192.0.2.5:8080#live"))
        assertEquals("fe80::1" to 554, hostAndPort("rtsp://[fe80::1]:554?inst=1"))
    }

    @Test
    fun aPasswordCanHoldTheMarksThatEndAHost() {
        for (password in listOf("p?ss", "p#ss", "p?s=s", "p@s?s#", "12?34", "12?x=34", "p@s?x=1")) {
            val address = "rtsp://admin:$password@192.0.2.5:554/live"
            assertEquals("192.0.2.5" to 554, hostAndPort(address), address)
            assertEquals(Credentials("admin", password), signIn(address), address)
        }
    }

    @Test
    fun anAtSignInAQueryIsNotASignIn() {
        for (address in listOf("http://192.0.2.5:80?user=admin&pwd=p@ss", "http://192.0.2.5:80/?user=admin&pwd=p@ss")) {
            assertEquals("192.0.2.5" to 80, hostAndPort(address), address)
            assertEquals(null, signIn(address), address)
        }
        assertEquals("fe80::1" to 80, hostAndPort("http://[fe80::1]:80?user=admin&pwd=p@ss"))
        assertEquals(Credentials("admin", "hunter22"), signIn("rtsp://admin:hunter22@192.0.2.5?key=p@ss"))
    }

    @Test
    fun bracketsIpv6Once() {
        assertEquals("192.168.1.20", urlHost("192.168.1.20"))
        assertEquals("[fe80::1]", urlHost("fe80::1"))
        assertEquals("[fe80::1]", urlHost("[fe80::1]"))
    }

    @Test
    fun onlyTlsSchemesAreSecure() {
        assertEquals(listOf(true, true, false, false, false), listOf("HTTPS://192.0.2.5", " rtsps://192.0.2.5:7441/live", "http://192.0.2.5", "rtsp://192.0.2.5", "192.0.2.5").map(::isSecure))
    }

    @Test
    fun readsTheSchemeInLowerCaseOrNoneWithoutOne() {
        assertEquals(listOf("rtsp", "rtsps", " rtsp", "", ""), listOf("RtSp://192.0.2.5/live", "rtsps://192.0.2.5:7441/live", " rtsp://192.0.2.5", "192.0.2.5:554", "").map(::scheme))
    }

    @Test
    fun webControlsLeaveOutTheUsualPort() {
        assertEquals("http://192.168.1.20", webUrl("192.168.1.20", 80))
        assertEquals("http://192.168.1.20:8080", webUrl("192.168.1.20", 8080))
        assertEquals("http://[fe80::1]:88", webUrl("fe80::1", 88))
        assertEquals("https://192.0.2.5", webUrl("192.0.2.5", 443, secure = true))
        assertEquals("https://192.0.2.5:8443", webUrl("192.0.2.5", 8443, secure = true))
        assertEquals("https://192.0.2.5:80", webUrl("192.0.2.5", 80, secure = true))
    }

    @Test
    fun aDeviceFoundIsTheCameraAlreadyAdded() {
        val device = DiscoveredDevice("http://[fe80::1]:8080/onvif/device_service")
        assertEquals(hostAndPort("rtsp://admin:secret@[fe80::1]:554/live").first, device.host)
        assertEquals("cam.local", DiscoveredDevice("rtsp://cam.local:554").host)
        assertEquals("RTSP", DiscoveredDevice("rtsp://cam.local:554").protocol)
        assertEquals("ONVIF", DiscoveredDevice("http://192.0.2.220:8556/onvif/device_service").protocol)
    }

    @Test
    fun aNameNeverHoldsASignIn() {
        assertEquals("192.0.2.5", nameWithoutSignIn("rtsp://admin:hunter22@192.0.2.5:8554/live"))
        assertEquals("192.0.2.5", nameWithoutSignIn("rtsp://admin:p/a#s@s@192.0.2.5/live"))
        assertEquals("192.0.2.5", nameWithoutSignIn("admin:hunter22@192.0.2.5"))
        assertEquals("192.0.2.5", nameWithoutSignIn("http://192.0.2.5/snap.cgi?user=admin&pwd=hunter22"))
        assertEquals("192.0.2.5", nameWithoutSignIn("rtsp://192.0.2.5:554/user=admin_password=hunter22_channel=1"))
        assertEquals("192.0.2.5", nameWithoutSignIn("http://192.0.2.5?user=admin&pwd=hunter22"))
        assertEquals("192.0.2.5", nameWithoutSignIn("rtsp://admin:p?ss@192.0.2.5/live"))
        assertEquals("192.0.2.5", nameWithoutSignIn("rtsp://admin:p@s/x=1@192.0.2.5"))
        assertEquals("192.0.2.5", nameWithoutSignIn("admin:12?x=34@192.0.2.5"))
        assertEquals("192.0.2.5", nameWithoutSignIn("http://192.0.2.5/snap.cgi?user=admin&pwd=p@ss"))
        assertEquals("192.0.2.5", nameWithoutSignIn("rtsp://192.0.2.5:554/user=admin_password=p@ss_channel=1"))
        // As Vigil named a camera after an address with no path.
        assertEquals("192.0.2.5", nameWithoutSignIn("192.0.2.5?user=admin&pwd=hunter22"))
        assertEquals("cam 2", nameWithoutSignIn("cam?user=admin&pwd=hunter22 2"))
        assertEquals("192.0.2.5 2", nameWithoutSignIn("rtsp://admin:hunter22@192.0.2.5/live 2"))
        for (name in listOf("Front door", "Shop @ night", "me@home", "Gate: left @ back", "Gate:left@back", "Garden 2", "Garden?", "Who is it?", "Gate?side=left", "192.0.2.5")) {
            assertEquals(name, nameWithoutSignIn(name))
        }
    }
}
