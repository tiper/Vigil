package io.github.tiper.vigil.feature.viewer

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import io.github.tiper.vigil.domain.model.PtzVelocity
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HeldMoveTest {
    private val zoomIn = PtzVelocity(zoom = PTZ_SPEED)
    private val left = PtzVelocity(pan = -PTZ_SPEED)
    private val sent = mutableListOf<PtzVelocity?>()
    private val held = HeldMove(onMove = { sent += it }, onStop = { sent += null })

    @Test
    fun aHeldKeyMovesOnceAndStopsWhenLetGo() {
        repeat(3) { assertTrue(held.onKey(Key.DirectionLeft, KeyEventType.KeyDown, left)) }
        assertTrue(held.onKey(Key.DirectionLeft, KeyEventType.KeyUp, left))
        assertEquals(listOf(left, null), sent)
    }

    @Test
    fun aZoomStopsEvenIfTheCameraNoLongerSaysItZooms() {
        held.onKey(Key.Plus, KeyEventType.KeyDown, zoomIn)
        assertTrue(held.onKey(Key.Plus, KeyEventType.KeyUp, velocity = null))
        held.onKey(Key.DirectionLeft, KeyEventType.KeyDown, left)
        assertEquals(listOf(zoomIn, null, left), sent)
    }

    @Test
    fun keysThatMoveNothingAreLeftAlone() {
        assertFalse(held.onKey(Key.Plus, KeyEventType.KeyDown, velocity = null))
        assertFalse(held.onKey(Key.Plus, KeyEventType.KeyUp, velocity = null))
        assertEquals(emptyList(), sent)
    }

    @Test
    fun aKeyStillHeldWhenTheKeysGoStopsTheCamera() {
        held.onKey(Key.DirectionLeft, KeyEventType.KeyDown, left)
        held.release()
        assertEquals(listOf(left, null), sent)
        // Letting go afterwards stops nothing more.
        held.onKey(Key.DirectionLeft, KeyEventType.KeyUp, left)
        assertEquals(listOf(left, null), sent)
    }

    @Test
    fun keysGoingWithNothingHeldSendNothing() {
        held.release()
        assertEquals(emptyList(), sent)
    }
}
