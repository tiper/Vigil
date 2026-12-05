package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.CameraBrand
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CameraBrandTest {
    @Test
    fun everyBrandsMainStreamLeadsToItsSubStream() {
        for (brand in CameraBrand.all) {
            val sub = brand.subPath?.let { "rtsp://cam.local:554$it" }
            assertEquals(sub, CameraBrand.subStreamOf("rtsp://cam.local:554${brand.mainPath}"), brand.name)
        }
    }

    @Test
    fun anyHikvisionChannelHasASubStream() {
        assertEquals("rtsp://cam.local/Streaming/Channels/202", CameraBrand.subStreamOf("rtsp://cam.local/Streaming/Channels/201"))
        assertEquals("rtsp://cam.local/streaming/channels/1002", CameraBrand.subStreamOf("rtsp://cam.local/streaming/channels/1001"))
        assertNull(CameraBrand.subStreamOf("rtsp://cam.local/Streaming/Channels/102"))
        assertNull(CameraBrand.subStreamOf("rtsp://cam.local/Streaming/Channels/01"))
    }

    @Test
    fun keepsTheRestOfTheAddress() {
        assertEquals("rtsps://me:pw@cam.local:322/stream2", CameraBrand.subStreamOf("rtsps://me:pw@cam.local:322/stream1"))
    }

    @Test
    fun unknownAddressesHaveNone() {
        assertNull(CameraBrand.subStreamOf("rtsp://cam.local/somewhere"))
        assertNull(CameraBrand.subStreamOf("rtsp://cam.local"))
        assertNull(CameraBrand.subStreamOf("not an address"))
    }
}
