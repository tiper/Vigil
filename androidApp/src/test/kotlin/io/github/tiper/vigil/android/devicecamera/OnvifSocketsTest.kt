package io.github.tiper.vigil.android.devicecamera

import io.github.tiper.vigil.rtsp.server.onvifUuid
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class OnvifSocketsTest {

    @Test
    fun theSameDeviceKeepsTheSameOnvifIdentity() {
        assertEquals(onvifUuid("Kitchen phone"), onvifUuid("Kitchen phone"))
        assertNotEquals(onvifUuid("Kitchen phone"), onvifUuid("Hall phone"))
    }

    @Test
    fun theIdentityIsShapedLikeAUuid() {
        val uuid = onvifUuid("Kitchen phone")
        assertTrue(Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}").matches(uuid), uuid)
    }
}
