package io.github.tiper.vigil.android.devicecamera

import kotlin.test.Test
import kotlin.test.assertEquals

class CameraNoticeTest {
    private val foreground = mutableListOf<Int>()
    private val updates = mutableListOf<Pair<Int, Boolean>>()
    private val notice = CameraNotice(becomeForeground = { foreground += it }, update = { viewers, needsOpening -> updates += viewers to needsOpening })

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
    fun comingOnScreenStartsWithTheLastCount() {
        notice.viewers(3)
        notice.start()
        assertEquals(listOf(3), foreground)
    }
}
