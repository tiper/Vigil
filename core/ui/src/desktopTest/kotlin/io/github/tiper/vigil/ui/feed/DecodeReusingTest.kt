package io.github.tiper.vigil.ui.feed

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame

/** The bitmap reuse Android's JPEG decoding goes through, without Android. */
class DecodeReusingTest {
    private class Picture(val bytes: Int) {
        var decoded = 0
    }

    private val ring = FrameRing<Picture>()

    private fun decode(bytes: Int, refuse: Boolean = false): Picture = ring.decodeReusing(
        fits = { it.bytes >= bytes },
        into = {
            if (refuse) throw IllegalArgumentException("Doesn't fit")
            it.decoded++
        },
        new = { Picture(bytes) },
    )

    /** Shows and draws [picture], as the screen does. */
    private fun display(picture: Picture) {
        ring.shown(picture)
        ring.drawn(picture)
    }

    @Test
    fun decodesIntoAFreeOneThatFits() {
        val first = decode(4).also(::display)
        decode(4).also(::display)
        decode(4).also(::display)
        val reused = decode(4)
        assertSame(first, reused)
        assertEquals(1, reused.decoded)
    }

    @Test
    fun aNewOneWhereNoneFits() {
        repeat(3) { display(decode(4)) }
        val bigger = decode(8)
        assertEquals(8, bigger.bytes)
        assertEquals(4, ring.kept())
    }

    @Test
    fun aNewOneWhenTheDecoderTurnsTheOldOneDown() {
        val first = decode(4).also(::display)
        repeat(2) { display(decode(4)) }
        val fresh = decode(4, refuse = true)
        assertNotSame(first, fresh)
        assertEquals(0, fresh.decoded)
        // The refused one stays given out until a newer one is shown, then is free again.
        assertNull(ring.take { it === first })
        display(fresh)
        assertSame(first, ring.take { it === first })
    }

    @Test
    fun withoutARingEachIsNew() {
        val none: FrameRing<Picture>? = null
        val a = none.decodeReusing({ true }, { error("Nothing to reuse") }) { Picture(1) }
        val b = none.decodeReusing({ true }, { error("Nothing to reuse") }) { Picture(1) }
        assertNotSame(a, b)
    }
}
