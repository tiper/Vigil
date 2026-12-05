package io.github.tiper.vigil.domain.diagnostics

import kotlin.test.Test
import kotlin.test.assertEquals

class RedactorTest {
    private val redact = Redactor(listOf("Garage", "Garage door", "Up"))

    @Test
    fun addressesAndSignInsGo() {
        assertEquals(
            "Connect timeout [url=rtsp://<address>] then http://<address>",
            redact("Connect timeout [url=rtsp://admin:s3cret@192.0.2.5:554/Streaming/Channels/101] then http://cam.home.lan/snap?pwd=x"),
        )
    }

    @Test
    fun bareAddressesGo() {
        assertEquals(
            "No route to <address> or <address> (<mac>), from <email>",
            redact("No route to 192.168.1.20:8080 or fe80::1c2b:3a4d:5e6f:7a8b (A4:5E:60:12:34:56), from me@example.com"),
        )
    }

    @Test
    fun bracketedAddressesGo() {
        assertEquals("Failed (rtsp://<address>) at 12:30:45", redact("Failed (rtsp://u:p@[fe80::1]:554/live) at 12:30:45"))
    }

    @Test
    fun cameraNamesGoWholeFirst() {
        assertEquals("<camera> stopped; <camera> too", redact("Garage door stopped; garage too"))
    }

    @Test
    fun shortNamesAndOrdinaryTextStay() {
        val text = "Up to 3 frames dropped in H.264 at 1.5 Mbit/s, version 2.4.21"
        assertEquals(text, redact(text))
    }
}
