package io.github.tiper.vigil.android.devicecamera

import io.github.tiper.vigil.domain.model.DeviceCameraInterruption
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class CameraNoticeTest {
    private val paused = DeviceCameraInterruption(DeviceCameraInterruption.Kind.Paused, Instant.fromEpochSeconds(1_700_000_000))
    private val foreground = mutableListOf<Int>()
    private val updates = mutableListOf<Pair<Int, Boolean>>()
    private val told = mutableListOf<DeviceCameraInterruption?>()
    private val notice = CameraNotice(
        becomeForeground = { viewers, interruption ->
            foreground += viewers
            told += interruption
        },
        update = { viewers, needsOpening, interruption ->
            updates += viewers to needsOpening
            told += interruption
        },
    )

    @Test
    fun viewersComingAndGoingNeverStartTheForegroundAgain() {
        notice.start()
        notice.viewers(1)
        notice.viewers(2)
        notice.viewers(0)
        assertEquals(listOf(0), foreground)
        assertEquals(listOf(1 to false, 2 to false, 0 to false), updates)
    }

    @Test
    fun theSameCountIsntPostedAgain() {
        notice.viewers(1)
        notice.viewers(1)
        assertEquals(listOf(1 to false), updates)
    }

    @Test
    fun aCameraBackAfterAskingToOpenSaysSoEvenWithTheSameCount() {
        notice.needsOpening()
        notice.viewers(0)
        assertEquals(listOf(0 to true, 0 to false), updates)
    }

    @Test
    fun anInterruptionLeavesTheRestAsItWas() {
        notice.viewers(2)
        notice.interrupted(paused)
        notice.interrupted(paused)
        notice.needsOpening()
        notice.interrupted(null)
        assertEquals(listOf(2 to false, 2 to false, 0 to true, 0 to true), updates)
        assertEquals(listOf(null, paused, paused, null), told)
        assertEquals(emptyList(), foreground)
    }

    @Test
    fun anInterruptionIsStillToldAsViewersComeAndVigilOpens() {
        notice.interrupted(paused)
        notice.viewers(1)
        notice.start()
        assertEquals(listOf<DeviceCameraInterruption?>(paused, paused, paused), told)
    }

    @Test
    fun comingOnScreenStartsWithTheLastCount() {
        notice.viewers(3)
        notice.start()
        assertEquals(listOf(3), foreground)
    }
}
