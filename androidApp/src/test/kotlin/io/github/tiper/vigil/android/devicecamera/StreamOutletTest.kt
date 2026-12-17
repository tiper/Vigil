package io.github.tiper.vigil.android.devicecamera

import io.github.tiper.vigil.rtsp.server.RtspServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StreamOutletTest {
    private val whole = server()
    private val grids = server()
    private val outlet = StreamOutlet(whole)

    private val sps = byteArrayOf(0x67, 66, 0, 30)
    private val otherSps = byteArrayOf(0x67, 77, 0, 30)
    private val pps = byteArrayOf(0x68, 1)
    private val keyframe = listOf(byteArrayOf(0x65, 1))

    private fun server() = RtspServer("vigil", "secret", "/camera", nonce = { "n" }).apply { keepStills(true) }

    @Test
    fun leavesGridsToTheirOwnStream() {
        outlet.parameterSets(sps, pps)
        outlet.videoFrame(keyframe, timeUs = 1, keyframe = true)

        assertEquals(1, whole.latestKeyframe.value?.timestamp)
        assertNull(grids.h264Profile)
        assertNull(grids.latestKeyframe.value)
    }

    @Test
    fun givesGridsTheWholeStream() {
        outlet.parameterSets(sps, pps)
        outlet.serveToo(grids)
        outlet.videoFrame(keyframe, timeUs = 1, keyframe = true)

        assertEquals("Baseline", grids.h264Profile)
        assertEquals(1, whole.latestKeyframe.value?.timestamp)
        assertEquals(1, grids.latestKeyframe.value?.timestamp)
    }

    @Test
    fun gridsHearOfParametersLearntLater() {
        outlet.serveToo(grids)
        outlet.parameterSets(sps, pps)

        assertEquals("Baseline", grids.h264Profile)
    }

    @Test
    fun replacesWhatAnEarlierSmallerStreamLeft() {
        grids.parameterSets(otherSps, pps)
        outlet.parameterSets(sps, pps)
        outlet.serveToo(grids)

        assertEquals("Baseline", grids.h264Profile)
    }
}
