package io.github.tiper.vigil.sync

import kotlin.test.Test
import kotlin.test.assertEquals

class DnsSdTest {
    @Test
    fun readsACameraAnnouncingRtsp() {
        // A XiaoFang with Dafang Hacks answering a "_rtsp._tcp.local" question: PTR, SRV, TXT, A.
        val answer = (
            "000084000001000100000003055f72747370045f746370056c6f63616c00000c0001c00c000c00010000000a000b085869616f46616e67c00c" +
                "c02e002100010000000a001100000000216a085869616f46616e67c017c02e001000010000000a000100c04b000100010000000a0004c000026a"
            ).chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        assertEquals(listOf(DnsSdService("XiaoFang", "192.0.2.106", 8554)), DnsSd.services(answer, "192.0.2.200", "_rtsp._tcp"))
        assertEquals(emptyList(), DnsSd.services(answer, "192.0.2.106", "_http._tcp"))
    }

    @Test
    fun asksForTheServiceType() {
        val question = Mdns.parse(DnsSd.query("_rtsp._tcp"))!!.questions.single()
        assertEquals("_rtsp._tcp.local", question.name)
        assertEquals(Mdns.PTR, question.type)
    }
}
