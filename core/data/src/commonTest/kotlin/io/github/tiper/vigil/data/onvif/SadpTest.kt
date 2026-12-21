package io.github.tiper.vigil.data.onvif

import io.github.tiper.vigil.domain.model.DiscoveredDevice
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SadpTest {

    /** A camera's reply, as SADP captures show it, with documentation addresses. */
    private fun probeMatch(address: String = "192.0.2.64", activated: String = "true", description: String = "DS-2CD2143G0-I") =
        """<?xml version="1.0" encoding="UTF-8" ?>
        <ProbeMatch>
        <Uuid>5A0E5D5B-2C61-4F7B-9C4F-0D1A2B3C4D5E</Uuid>
        <Types>inquiry</Types>
        <DeviceType>138153</DeviceType>
        <DeviceDescription>$description</DeviceDescription>
        <DeviceSN>${description}20190101AAWRD00000000</DeviceSN>
        <CommandPort>8000</CommandPort>
        <HttpPort>80</HttpPort>
        <MAC>00-00-5e-00-53-01</MAC>
        <IPv4Address>$address</IPv4Address>
        <IPv4SubnetMask>255.255.255.0</IPv4SubnetMask>
        <IPv4Gateway>192.0.2.1</IPv4Gateway>
        <IPv6Address>::</IPv6Address>
        <IPv6Gateway>::</IPv6Gateway>
        <IPv6MaskLen>64</IPv6MaskLen>
        <DHCP>false</DHCP>
        <AnalogChannelNum>0</AnalogChannelNum>
        <DigitalChannelNum>1</DigitalChannelNum>
        <SoftwareVersion>V5.5.82build 190909</SoftwareVersion>
        <DSPVersion>V7.3 build 190909</DSPVersion>
        <BootTime>2026-12-01 10:00:00</BootTime>
        <Activated>$activated</Activated>
        <PasswordResetAbility>true</PasswordResetAbility>
        </ProbeMatch>"""

    @Test
    fun aProbeAsksForAnInquiryWithAnUppercaseUuid() {
        val probe = XmlElement.parse(Sadp.probe())
        assertEquals("Probe", probe.name)
        assertEquals("inquiry", probe.child("Types")?.text)
        val uuid = probe.child("Uuid")!!.text
        assertEquals(36, uuid.length)
        assertEquals(uuid.uppercase(), uuid)
    }

    @Test
    fun aReplyIsAHikvisionAtItsAddress() {
        assertEquals(
            DiscoveredDevice(url = "rtsp://192.0.2.64", hardware = "Hikvision DS-2CD2143G0-I"),
            Sadp.parse(probeMatch(), from = "192.0.2.64"),
        )
    }

    @Test
    fun anUnactivatedCameraSaysSo() {
        assertTrue(Sadp.parse(probeMatch(activated = "false"), from = "192.0.2.64")!!.needsActivation)
        assertFalse(Sadp.parse(probeMatch(), from = "192.0.2.64")!!.needsActivation)
    }

    @Test
    fun withoutAnAddressInTheReplyTheSendersIsTaken() {
        val reply = "<ProbeMatch><Types>inquiry</Types><DeviceDescription></DeviceDescription></ProbeMatch>"
        assertEquals(DiscoveredDevice(url = "rtsp://192.0.2.9", hardware = "Hikvision"), Sadp.parse(reply, from = "192.0.2.9"))
    }

    @Test
    fun anythingElseIsLeftOut() {
        assertNull(Sadp.parse(Sadp.probe(), from = "192.0.2.5"))
        assertNull(Sadp.parse("<ProbeMatch><IPv4Address>192.0.2.5", from = "192.0.2.5"))
        assertNull(Sadp.parse("not xml at all \u0000ÿ", from = "192.0.2.5"))
        assertNull(Sadp.parse("", from = "192.0.2.5"))
        assertNull(Sadp.parse(probeMatch(address = "999.1.2.3"), from = "camera.local"))
        assertNull(Sadp.parse(probeMatch(address = "0.0.0.0"), from = ""))
    }

    @Test
    fun aSignedOctetIsNoAddressSoTheSendersIsTaken() {
        assertEquals("rtsp://192.0.2.64", Sadp.parse(probeMatch(address = "-0.0.2.64"), from = "192.0.2.64")?.url)
        assertEquals("rtsp://192.0.2.64", Sadp.parse(probeMatch(address = "+192.0.2.64"), from = "192.0.2.64")?.url)
    }

    @Test
    fun aGroupOrBroadcastAddressIsNoDevicesSoTheSendersIsTaken() {
        assertEquals("rtsp://192.0.2.64", Sadp.parse(probeMatch(address = "239.255.255.250"), from = "192.0.2.64")?.url)
        assertEquals("rtsp://192.0.2.64", Sadp.parse(probeMatch(address = "255.255.255.255"), from = "192.0.2.64")?.url)
    }

    @Test
    fun aPaddedAddressIsNotTakenSoTheCameraIsNotListedTwice() {
        assertEquals("rtsp://192.168.1.64", Sadp.parse(probeMatch(address = "192.168.001.064"), from = "192.168.1.64")?.url)
    }

    @Test
    fun leavesOutIndoorStationsButKeepsTheDoorStation() {
        assertNull(Sadp.parse(probeMatch("192.0.2.103", description = "DS-KH6320-WTE1"), from = "192.0.2.103"))
        assertEquals("rtsp://192.0.2.104", Sadp.parse(probeMatch("192.0.2.104", description = "DS-KD8003-IME1(B)"), from = "192.0.2.104")?.url)
    }
}
