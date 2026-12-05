package io.github.tiper.vigil.ui.feed

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame

class FrameRingTest {
    private class Picture(val bytes: Int)

    private val ring = FrameRing<Picture>()

    /** Gives out the free one that fits, or a new one, as the decoder does. */
    private fun next(bytes: Int = 1): Picture = ring.take { it.bytes >= bytes } ?: Picture(bytes).also(ring::add)

    /** Shows and draws [picture], as the screen does. */
    private fun display(picture: Picture) {
        ring.shown(picture)
        ring.drawn(picture)
    }

    @Test
    fun reusesNothingUntilANewerOneIsShown() {
        val first = next()
        assertNull(ring.take { true })
        display(first)
        assertNull(ring.take { true })
    }

    @Test
    fun neverWritesTheLastTwoDrawn() {
        val a = next().also(::display)
        val b = next().also(::display)
        val c = next().also(::display)
        // a is two drawings back, so the render thread is done with it.
        assertSame(a, ring.take { true })
        assertNull(ring.take { true })
        ring.drawn(c)
        assertNull(ring.take { it === b })
    }

    @Test
    fun drawingTheSameOneAgainFreesNothing() {
        val a = next().also(::display)
        val b = next().also(::display)
        ring.drawn(b)
        ring.drawn(b)
        assertNull(ring.take { it === a })
    }

    @Test
    fun neverWritesOneOnItsWayToTheScreen() {
        val a = next().also(::display)
        val b = next().also(::display)
        next().also(::display)
        // Given out but not yet shown: on its way, or waiting to be.
        val waiting = next()
        assertSame(a, waiting)
        val alsoWaiting = next()
        assertEquals(4, ring.kept())
        assertNull(ring.take { it === waiting || it === alsoWaiting || it === b })
    }

    @Test
    fun aDroppedOneIsFreeOnceANewerOneIsShown() {
        val a = next().also(::display)
        val b = next().also(::display)
        val dropped = next()
        val newer = next()
        display(newer)
        ring.drawn(newer)
        assertSame(dropped, ring.take { it === dropped })
        // a is two drawings back; b is still being read.
        assertSame(a, ring.take { it === a })
        assertNull(ring.take { it === b })
    }

    @Test
    fun aNewOneMakesRoomByLettingAFreeOneGo() {
        repeat(4) { display(next(it + 1)) }
        // The first two are free, but too small.
        display(next(10))
        assertEquals(4, ring.kept())
        next(20)
        next(30)
        assertEquals(4, ring.kept())
        // With none free, it keeps more for a while rather than write over one.
        next(40)
        next(50)
        assertEquals(6, ring.kept())
    }

    @Test
    fun keepsNoMoreThanItsSizeOnceTheExtraOnesAreFree() {
        repeat(4) { display(next()) }
        // A stall: none free while these wait, so it grows.
        val waiting = List(5) { next() }
        assertEquals(7, ring.kept())
        waiting.forEach(::display)
        repeat(10) { display(next()) }
        assertEquals(4, ring.kept())
    }

    @Test
    fun aSteadyStreamNeedsNoNewOnes() {
        val given = HashSet<Picture>()
        repeat(100) { display(next().also { given += it }) }
        assertEquals(3, given.size)
    }

    @Test
    fun nothingGivenOutWhileInUse() {
        // Two waiting on their way to the screen; the one drawn and the one before it still read.
        val waiting = ArrayDeque<Picture>()
        var drawn: Picture? = null
        var drawnBefore: Picture? = null
        repeat(200) {
            val picture = next()
            check(picture !in waiting && picture !== drawn && picture !== drawnBefore) { "Given out again while still in use" }
            waiting += picture
            if (waiting.size > 2) {
                val shown = waiting.removeFirst()
                display(shown)
                drawnBefore = drawn
                drawn = shown
            }
        }
        assertEquals(5, ring.kept())
    }
}
