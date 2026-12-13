package io.github.tiper.vigil.android.devicecamera

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KeepRunningNotificationTest {
    @Test
    fun asksWhileThePhoneMayPauseVigil() = assertTrue(asksToKeepRunning(needsOpening = false, mayBePaused = true))

    @Test
    fun doesntAskOnceVigilMayRun() = assertFalse(asksToKeepRunning(needsOpening = false, mayBePaused = false))

    @Test
    fun askingToOpenVigilComesFirst() = assertFalse(asksToKeepRunning(needsOpening = true, mayBePaused = true))
}
