package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.TalkLoudness
import io.github.tiper.vigil.domain.usecase.louder
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LouderClipTest {
    private fun clip(vararg samples: Int) = ByteArray(samples.size * 2).also {
        samples.forEachIndexed { index, sample ->
            it[index * 2] = sample.toByte()
            it[index * 2 + 1] = (sample shr 8).toByte()
        }
    }

    private fun ByteArray.samples() = List(size / 2) { ((this[it * 2].toInt() and 0xFF) or (this[it * 2 + 1].toInt() shl 8)).toShort().toInt() }

    @Test
    fun quietSpeechComesUpToFull() {
        val speech = IntArray(1000) { if (it % 2 == 0) 4000 else -2000 }
        val raised = louder(clip(*speech)).samples()
        assertEquals(listOf(32000, -16000), raised.take(2))
    }

    @Test
    fun aVeryQuietClipIsRaisedOnlySoFar() {
        assertEquals(listOf(3200, -1600), louder(clip(200, -100)).samples())
    }

    @Test
    fun roomNoiseStaysAsItIs() {
        val noise = clip(20, -30, 40)
        assertContentEquals(noise, louder(noise))
    }

    @Test
    fun aLoudClipIsLeftAlone() {
        assertEquals(listOf(32000, -32000), louder(clip(32000, -32000)).samples())
    }

    @Test
    fun aClickDoesntSetTheLevel() {
        val speech = IntArray(999) { if (it % 2 == 0) 2000 else -2000 } + 32000
        val raised = louder(clip(*speech)).samples()
        assertTrue(abs(raised[0]) >= 30000, "came out at ${raised[0]}")
        assertTrue(raised.all { abs(it) <= 32000 })
    }

    @Test
    fun loudnessSetsWhereItEndsUp() {
        val speech = IntArray(1000) { if (it % 2 == 0) 4000 else -2000 }
        assertEquals(listOf(11200, -5600), louder(clip(*speech), TalkLoudness.Quiet).samples().take(2))
        assertEquals(listOf(32000, -32000), louder(clip(*speech), TalkLoudness.Max).samples().take(2))
    }

    @Test
    fun anEmptyClipStaysEmpty() {
        assertEquals(0, louder(ByteArray(0)).size)
    }
}
