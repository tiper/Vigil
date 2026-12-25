package io.github.tiper.vigil.sync

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.testTimeSource

@OptIn(ExperimentalCoroutinesApi::class)
class MdnsDiscoveryTest {
    private val socket = object : MdnsSocket {
        override val packets = MutableSharedFlow<Pair<String, ByteArray>>()

        override suspend fun send(packet: ByteArray) = Unit

        override fun addresses() = emptyList<String>()
    }

    private val tv = Device("tv", "192.0.2.10")
    private val phone = Device("phone", "192.0.2.11")
    private var found = emptyList<SyncService>()

    /** What [name] announces, one record at a time. */
    private class Device(name: String, ip: String) {
        val service = SyncService(SyncAdvert(SyncDevice(name, name), 40123, group = null, pairing = false), ip)
        private val instance = Mdns.instanceName(name)
        val ptr = Mdns.Ptr(Mdns.SERVICE, 120, instance)
        val srv = Mdns.Srv(instance, 120, service.advert.port, "$name.local")
        val txt = Mdns.Txt(instance, 120, service.advert.txt())
        val address = Mdns.Address("$name.local", 120, ip)
        val all = listOf(ptr, srv, txt, address)
    }

    private fun test(block: suspend TestScope.() -> Unit) = runTest {
        backgroundScope.launch { MdnsDiscovery(socket, testTimeSource).browse().collect { found = it } }
        runCurrent()
        block()
    }

    private suspend fun TestScope.hear(vararg records: Mdns.Record) {
        socket.packets.emit(SOURCE to packet(records.asList()))
        advanceTimeBy(1.milliseconds) // so the next packet is a later one
    }

    @Test
    fun recordsCanComeInAnyOrderAndInSeparatePackets() = test {
        for (record in tv.all.reversed()) hear(record)
        assertEquals(listOf(tv.service), found)
        for (record in phone.all) hear(record)
        assertEquals(listOf(tv.service, phone.service), found)
    }

    @Test
    fun aDevicesNameIsTheSameInCapitals() = test {
        val instance = tv.srv.name.uppercase()
        hear(tv.ptr, tv.srv.copy(name = instance), tv.txt, tv.address)
        assertEquals(listOf(tv.service), found)
        hear(tv.ptr.copy(ttl = 0, target = instance))
        assertEquals(emptyList(), found)
    }

    @Test
    fun aDeviceStaysWhileItAnnouncesItself() = test {
        repeat(10) {
            hear(*tv.all.toTypedArray())
            advanceTimeBy(1.minutes)
            assertEquals(listOf(tv.service), found)
        }
    }

    @Test
    fun anAddressLastsAsLongAsTheDeviceUsingIt() = test {
        hear(tv.ptr.copy(ttl = 4500), tv.srv, tv.txt, tv.address)
        advanceTimeBy(10.minutes)
        hear(phone.ptr)
        assertEquals(listOf(tv.service), found)
    }

    @Test
    fun nothingIsKeptOfADeviceThatExpired() = test {
        hear(*tv.all.toTypedArray())
        advanceTimeBy(131.seconds)
        assertEquals(emptyList(), found)

        hear(tv.ptr)
        assertEquals(emptyList(), found)
        hear(tv.srv, tv.txt)
        assertEquals(listOf(tv.service.copy(host = SOURCE)), found)
    }

    @Test
    fun nothingIsKeptOfADeviceThatSaidGoodbye() = test {
        hear(*tv.all.toTypedArray())
        hear(tv.ptr.copy(ttl = 0), tv.srv.copy(ttl = 0), tv.txt.copy(ttl = 0), tv.address.copy(ttl = 0))
        assertEquals(emptyList(), found)

        hear(tv.ptr)
        assertEquals(emptyList(), found)
        hear(*tv.all.toTypedArray())
        assertEquals(listOf(tv.service), found)
    }

    @Test
    fun recordsOfADeviceNeverListedExpireToo() = test {
        hear(tv.srv, tv.txt)
        advanceTimeBy(131.seconds)
        hear(tv.ptr)
        assertEquals(emptyList(), found)
    }

    @Test
    fun onlyTheDevicesHeardLastAreKept() = test {
        hear(tv.srv, tv.txt)
        repeat(MANY) { hear(Device("other$it", "192.0.2.12").srv) }
        hear(phone.srv, phone.txt)
        hear(tv.ptr, phone.ptr)
        assertEquals(listOf(phone.service.copy(host = SOURCE)), found)
    }

    @Test
    fun onlyTheAddressesHeardLastAreKept() = test {
        hear(tv.address)
        repeat(MANY) { hear(Device("other$it", "192.0.2.12").address) }
        hear(phone.address)
        hear(tv.ptr, tv.srv, tv.txt)
        hear(phone.ptr, phone.srv, phone.txt)
        assertEquals(listOf(tv.service.copy(host = SOURCE), phone.service), found)
    }

    @Test
    fun otherServicesDontCrowdOutADevice() = test {
        hear(tv.srv, tv.txt)
        repeat(MANY) {
            val printer = "printer$it._ipp._tcp.local"
            hear(Mdns.Ptr("_ipp._tcp.local", 120, printer), Mdns.Srv(printer, 120, 631, "printer.local"), Mdns.Txt(printer, 120, mapOf("id" to "$it")))
        }
        hear(tv.ptr, tv.address)
        assertEquals(listOf(tv.service), found)
    }

    /** A response of [records], as another device would send them. */
    private fun packet(records: List<Mdns.Record>): ByteArray {
        fun u16(value: Int) = byteArrayOf((value shr 8).toByte(), value.toByte())
        fun text(text: String) = byteArrayOf(text.length.toByte()) + text.encodeToByteArray()
        fun name(name: String) = name.split('.').fold(ByteArray(0)) { bytes, label -> bytes + text(label) } + 0
        return records.fold(u16(0) + u16(0x8400) + u16(0) + u16(records.size) + u16(0) + u16(0)) { bytes, record ->
            val (type, data) = when (record) {
                is Mdns.Ptr -> Mdns.PTR to name(record.target)
                is Mdns.Srv -> Mdns.SRV to u16(0) + u16(0) + u16(record.port) + name(record.target)
                is Mdns.Txt -> Mdns.TXT to record.entries.entries.fold(ByteArray(0)) { all, (key, value) -> all + text("$key=$value") }
                is Mdns.Address -> Mdns.A to record.ip.split('.').map { it.toInt().toByte() }.toByteArray()
            }
            bytes + name(record.name) + u16(type) + u16(1) + u16(0) + u16(record.ttl.toInt()) + u16(data.size) + data
        }
    }

    private companion object {
        /** Where every packet comes from: the host of a device whose address isn't known. */
        const val SOURCE = "192.0.2.99"
        const val MANY = 1_000
    }
}
