package io.github.tiper.vigil.rtsp

import kotlin.test.Test
import kotlin.test.assertEquals

class RtspLogTest {
    @Test
    fun aPasswordWithAnAtGoesWhole() {
        val log = mutableListOf<String>()
        RtspLog.sink = { log += it }
        try {
            RtspLog.log { "-> OPTIONS rtsp://admin:p@ss@192.0.2.5/live" }
        } finally {
            RtspLog.sink = null
        }
        assertEquals(listOf("-> OPTIONS rtsp://192.0.2.5/live"), log)
    }
}
