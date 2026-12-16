package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.CameraMoment
import io.github.tiper.vigil.domain.model.DeviceCameraInterruption
import io.github.tiper.vigil.domain.model.DeviceCameraInterruption.Kind.Closed
import io.github.tiper.vigil.domain.model.DeviceCameraInterruption.Kind.Paused
import io.github.tiper.vigil.domain.model.DeviceCameraSettings
import io.github.tiper.vigil.domain.model.closedSince
import io.github.tiper.vigil.domain.model.interrupted
import io.github.tiper.vigil.domain.model.interruptionSeen
import io.github.tiper.vigil.domain.model.makerListChecked
import io.github.tiper.vigil.domain.model.pausedBetween
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class DeviceCameraInterruptionTest {
    private val start = CameraMoment(Instant.fromEpochSeconds(1_700_000_000), sinceBoot = 3.hours, boot = 7, install = 1)

    private fun after(seconds: Int) = start.copy(at = start.at + seconds.seconds, sinceBoot = start.sinceBoot + seconds.seconds)

    @Test
    fun aLongGapIsAPauseFromTheMomentBeforeIt() {
        assertEquals(DeviceCameraInterruption(Paused, start.at), pausedBetween(start, after(60)))
    }

    @Test
    fun aSlowMomentIsntAPause() {
        assertNull(pausedBetween(start, after(59)))
    }

    @Test
    fun settingTheClockIsntAPause() {
        assertNull(pausedBetween(start, after(5).copy(at = start.at + 2.hours)))
    }

    @Test
    fun goneForLongWithoutBeingTurnedOffIsClosed() {
        assertEquals(DeviceCameraInterruption(Closed, start.at), closedSince(start, after(3_600)))
    }

    @Test
    fun broughtStraightBackByAndroidIsntClosed() {
        assertNull(closedSince(start, after(4 * 60)))
    }

    @Test
    fun theCameraStoppingWhileVigilRunsOnIsntClosed() {
        assertNull(closedSince(start, after(-600)))
    }

    @Test
    fun aRestartOfTheDeviceIsntClosed() {
        // Later in the next boot than the last one got, so only the count of them tells.
        assertNull(closedSince(start, after(3_600).copy(boot = 8)))
        assertNull(closedSince(start, after(3_600).copy(boot = 8, sinceBoot = 1.minutes)))
    }

    @Test
    fun anUpdateIsntClosed() {
        assertNull(closedSince(start, after(3_600).copy(install = 2)))
    }

    @Test
    fun failingByItselfIsntClosed() {
        assertNull(closedSince(start, after(3_600), failedAt = after(30).at))
    }

    @Test
    fun failingLongAfterItLastRanIsAPause() {
        // Frozen for hours, then ended for not answering: the freeze is what stopped the camera.
        assertEquals(DeviceCameraInterruption(Paused, start.at), closedSince(start, after(20_000), failedAt = after(14_400).at))
    }

    private val paused = DeviceCameraInterruption(Paused, start.at)
    private val later = DeviceCameraInterruption(Paused, after(600).at)
    private val closed = DeviceCameraInterruption(Closed, after(900).at)
    private val on = DeviceCameraSettings(enabled = true, makerListChecked = true)

    @Test
    fun anInterruptionTakesBackTheMakersTick() {
        val settings = on.interrupted(paused)
        assertEquals(paused, settings.interruption)
        assertFalse(settings.makerListChecked)
    }

    @Test
    fun onlyTheFirstPauseIsToldUntilItsSeenTo() {
        val settings = on.interrupted(paused)
        assertEquals(settings, settings.interrupted(later))
        assertEquals(later, settings.interruptionSeen().interrupted(later).interruption)
    }

    @Test
    fun beingClosedIsToldOverAPause() {
        val settings = on.interrupted(paused).interrupted(closed)
        assertEquals(closed, settings.interruption)
        assertEquals(settings, settings.interrupted(later))
    }

    @Test
    fun aCameraTurnedOffMeanwhileTellsNothing() {
        val off = on.copy(enabled = false)
        assertEquals(off, off.interrupted(paused))
    }

    @Test
    fun tickingTheMakersListSeesToTheInterruption() {
        val settings = on.interrupted(paused).makerListChecked(true)
        assertTrue(settings.makerListChecked)
        assertNull(settings.interruption)
        assertEquals(paused, on.interrupted(paused).makerListChecked(false).interruption)
    }
}
