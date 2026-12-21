package io.github.tiper.vigil.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MdnsTest {
    private val advert = SyncAdvert(SyncDevice("0f1e2d3c-aaaa-bbbb-cccc-000000000000", "Living room TV"), 40123, "a1b2c3d4e5f60718", pairing = true)

    @Test
    fun anAnnouncementReadsBack() {
        val packet = Mdns.parse(Mdns.announce(advert, listOf("192.168.1.20", "not an address"), ttl = 120))!!
        assertTrue(packet.response)
        val srv = packet.records.filterIsInstance<Mdns.Srv>().single()
        val txt = packet.records.filterIsInstance<Mdns.Txt>().single()
        assertEquals(Mdns.instanceName(advert.device.id), srv.name)
        assertEquals(advert, SyncAdvert.fromTxt(txt.entries, srv.port))
        assertEquals(listOf(Mdns.Address(Mdns.hostName(advert.device.id), 120, "192.168.1.20")), packet.records.filterIsInstance<Mdns.Address>())
        assertEquals(Mdns.instanceName(advert.device.id), packet.records.filterIsInstance<Mdns.Ptr>().single().target)
    }

    @Test
    fun aQueryForTheServiceIsAnswered() {
        val query = Mdns.parse(Mdns.query())!!
        assertTrue(Mdns.asksFor(query, advert))
    }

    @Test
    fun compressedNamesAreRead() {
        // "_vigil._tcp.local" PTR pointing at "tv._vigil._tcp.local", written with a pointer, as Bonjour does.
        val bytes = byteArrayOf(
            0, 0, 0x84.toByte(), 0, 0, 0, 0, 1, 0, 0, 0, 0,
            6, '_'.code.toByte(), 'v'.code.toByte(), 'i'.code.toByte(), 'g'.code.toByte(), 'i'.code.toByte(), 'l'.code.toByte(),
            4, '_'.code.toByte(), 't'.code.toByte(), 'c'.code.toByte(), 'p'.code.toByte(),
            5, 'l'.code.toByte(), 'o'.code.toByte(), 'c'.code.toByte(), 'a'.code.toByte(), 'l'.code.toByte(), 0,
            0, 12, 0, 1, 0, 0, 0, 120, 0, 5,
            2, 't'.code.toByte(), 'v'.code.toByte(), 0xC0.toByte(), 12,
        )
        assertEquals(Mdns.Ptr("_vigil._tcp.local", 120, "tv._vigil._tcp.local"), Mdns.parse(bytes)!!.records.single())
    }

    @Test
    fun aNameLongerThanDnsAllowsIsNotRead() {
        // 31 pointers, each to a label just before the last, spell a name of 31 × 63 letters.
        val label = listOf(63.toByte()) + List(63) { 'a'.code.toByte() }
        fun pointer(offset: Int) = listOf((0xC0 or (offset shr 8)).toByte(), offset.toByte())
        // After the 12-byte header, link n sits at 12 + 66n and points at the next one.
        val chain = (1..31).flatMap { next -> label + pointer(12 + next * 66) }
        val bytes = byteArrayOf(0, 0, 0x84.toByte(), 0, 0, 1, 0, 0, 0, 0, 0, 0) + chain + label + byteArrayOf(0, 0, 1, 0, 1)
        assertNull(Mdns.parse(bytes))
    }
}
