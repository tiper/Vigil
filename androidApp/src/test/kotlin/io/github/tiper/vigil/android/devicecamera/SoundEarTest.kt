package io.github.tiper.vigil.android.devicecamera

import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals

class SoundEarTest {
    private val told = mutableListOf<Float?>()
    private val ear = SoundEar { told += it }

    /** [seconds] of a tone as loud as [amplitude], in the microphone's chunks. */
    private fun hear(seconds: Double, amplitude: Double) {
        val samples = (seconds * SoundStream.RATE).toInt()
        val chunk = ByteArray(CHUNK)
        var at = 0
        while (at < samples) {
            var size = 0
            while (size < chunk.size && at < samples) {
                val sample = (amplitude * sin(2 * PI * 440 * at / SoundStream.RATE)).toInt()
                chunk[size++] = sample.toByte()
                chunk[size++] = (sample shr 8).toByte()
                at++
            }
            ear.heard(chunk, size)
        }
    }

    @Test
    fun tellsWhenACryStartsAndWhenItStops() {
        hear(5.0, amplitude = 30.0)
        hear(2.0, amplitude = 12_000.0)
        assertEquals(listOf<Float?>(20f), told)
        hear(4.0, amplitude = 30.0)
        assertEquals(listOf<Float?>(20f, null), told)
    }

    @Test
    fun tellsAgainAsASoundGrowsLouderSoEachViewerCanChoose() {
        hear(5.0, amplitude = 300.0)
        // About ten decibels over the room: only the most sensitive viewers care.
        hear(2.0, amplitude = 950.0)
        assertEquals(listOf<Float?>(8f), told)
        // Then far louder, for everyone.
        hear(2.0, amplitude = 6_000.0)
        assertEquals(listOf<Float?>(8f, 20f), told)
        hear(4.0, amplitude = 300.0)
        assertEquals(listOf<Float?>(8f, 20f, null), told)
    }

    @Test
    fun aQuietRoomTellsNothing() {
        hear(10.0, amplitude = 30.0)
        assertEquals(emptyList(), told)
    }

    @Test
    fun stoppingEndsWhatWasHeard() {
        hear(5.0, amplitude = 30.0)
        hear(2.0, amplitude = 12_000.0)
        ear.stop()
        assertEquals(listOf<Float?>(20f, null), told)
        // Nothing more to end.
        ear.stop()
        assertEquals(listOf<Float?>(20f, null), told)
    }

    private companion object {
        const val CHUNK = 2048
    }
}
