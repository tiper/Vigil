package io.github.tiper.vigil.feature.cameras.editor

import kotlin.test.Test
import kotlin.test.assertEquals

class CameraFormTest {
    @Test
    fun aPastedAddressSaysItsProtocol() {
        assertEquals(Protocol.Rtsp, CameraForm().withUrl(" rtsp://192.0.2.5/live").protocol)
        assertEquals(Protocol.Mjpeg, CameraForm(protocol = Protocol.Rtsp).withUrl("http://192.0.2.5/video").protocol)
    }

    @Test
    fun aProtocolChosenByHandStaysUntilTheAddressSaysOtherwise() {
        assertEquals(Protocol.Rtsp, CameraForm(protocol = Protocol.Rtsp).withUrl("192.0").protocol)
    }
}
