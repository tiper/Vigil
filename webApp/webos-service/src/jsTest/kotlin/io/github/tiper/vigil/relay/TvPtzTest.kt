package io.github.tiper.vigil.relay

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TvPtzTest {
    private val digest = """Digest realm="camera", nonce="abc", qop="auth""""

    @Test
    fun signsInWithDigestWhenTheCameraTakesIt() {
        val answer = authorizationFor("http://192.0.2.10/onvif/ptz", listOf("""Basic realm="camera"""", digest), "admin", "secret")
        assertTrue(answer!!.startsWith("Digest "), answer)
        assertTrue("""uri="/onvif/ptz"""" in answer, answer)
    }

    @Test
    fun sendsAPasswordAsItIsOnlyOverHttps() {
        assertNull(authorizationFor("http://192.0.2.10/onvif/ptz", listOf("""Basic realm="camera""""), "admin", "secret"))
        assertEquals("Basic YWRtaW46c2VjcmV0", authorizationFor("https://192.0.2.10/onvif/ptz", listOf("""Basic realm="camera""""), "admin", "secret"))
    }

    @Test
    fun findsADigestBehindABasicInOneHeader() {
        val answer = authorizationFor("http://192.0.2.10/onvif/ptz", listOf("""Basic realm="camera", $digest"""), "admin", "secret")
        assertTrue(answer!!.startsWith("Digest "), answer)
    }

    @Test
    fun signsInOnlyWhenAsked() {
        assertNull(authorizationFor("https://192.0.2.10/onvif/ptz", emptyList(), "admin", "secret"))
    }

    @Test
    fun keepsTheCamerasHost() {
        val device = "http://192.0.2.10/onvif/device_service"
        assertEquals("http://192.0.2.10/onvif/ptz", withHostOf("http://198.51.100.5/onvif/ptz", device))
        assertEquals("http://192.0.2.10/onvif/ptz", withHostOf("http://198.51.100.5:8000/onvif/ptz", device))
        assertEquals("http://192.0.2.10:8080/onvif/ptz", withHostOf("http://198.51.100.5/onvif/ptz", "http://192.0.2.10:8080/onvif/device_service"))
        assertEquals("192.0.2.10", hostOf(withHostOf("http:@attacker.example/x", device)))
        assertEquals("192.0.2.10", hostOf(withHostOf("http:attacker.example/x", device)))
        assertEquals("192.0.2.10", hostOf(withHostOf("//attacker.example/x", device)))
    }

    @Test
    fun takesTheDevicesSchemeAndPort() {
        assertEquals("https://192.0.2.10/onvif/ptz", withHostOf("http://198.51.100.5/onvif/ptz", "https://192.0.2.10/onvif/device_service"))
        assertEquals("https://192.0.2.10/onvif/ptz", withHostOf("http://198.51.100.5:443/onvif/ptz", "https://192.0.2.10/onvif/device_service"))
        assertEquals("https://192.0.2.10:8443/onvif/ptz", withHostOf("http://198.51.100.5/onvif/ptz", "https://192.0.2.10:8443/onvif/device_service"))
        assertEquals("http://192.0.2.10/onvif/ptz", withHostOf("https://198.51.100.5/onvif/ptz", "http://192.0.2.10/onvif/device_service"))
    }

    @Test
    fun refusesServicesThatArentWebAddresses() {
        val device = "http://192.0.2.10/onvif/device_service"
        assertNull(withHostOf("mailto:198.51.100.5/onvif/ptz", device))
        assertNull(withHostOf("ftp://198.51.100.5/onvif/ptz", device))
    }

    private fun hostOf(url: String?) = require("url").parse(url).hostname as String
}
