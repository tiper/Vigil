package io.github.tiper.vigil.domain.motion

import io.github.tiper.vigil.domain.model.SoundSensitivity
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SoundDetectorTest {
    private val rate = 8000

    /** [seconds] of a 440 Hz tone whose level is [decibels] below full scale, as 16-bit mono PCM. */
    private fun tone(decibels: Float, seconds: Double): ByteArray {
        val peak = 32767 * 10.0.pow(decibels / 20.0) * kotlin.math.sqrt(2.0)
        val samples = (rate * seconds).roundToInt()
        return ByteArray(samples * 2).also { pcm ->
            for (i in 0 until samples) {
                val value = (peak * sin(2 * PI * 440 * i / rate)).roundToInt().coerceIn(-32768, 32767)
                pcm[2 * i] = value.toByte()
                pcm[2 * i + 1] = (value shr 8).toByte()
            }
        }
    }

    /** Feeds [pcm] a tenth of a second at a time, as a camera sends it; how many sounds started. */
    private fun SoundDetector.hear(pcm: ByteArray, channels: Int = 1): Int {
        val chunk = rate * channels * 2 / 10
        return pcm.toList().chunked(chunk).count { update(it.toByteArray(), rate, channels) }
    }

    @Test
    fun aCryInAQuietRoomIsHeard() {
        val detector = SoundDetector(SoundSensitivity.Medium)
        assertEquals(0, detector.hear(tone(-70f, 10.0)))

        assertEquals(1, detector.hear(tone(-30f, 2.0)), "one sound, however long it lasts")
        assertTrue(detector.isHearing)
    }

    @Test
    fun itEndsOnceTheRoomIsQuietAgain() {
        val detector = SoundDetector(SoundSensitivity.Medium)
        detector.hear(tone(-70f, 5.0))
        detector.hear(tone(-30f, 1.0))

        detector.hear(tone(-70f, 2.5))

        assertFalse(detector.isHearing)
        assertEquals(1, detector.hear(tone(-30f, 1.0)), "and a new sound counts again")
    }

    @Test
    fun aKnockIsntASound() {
        val detector = SoundDetector(SoundSensitivity.High)
        detector.hear(tone(-70f, 5.0))

        // Three tenths of a second, short of the half second a sound needs.
        assertEquals(0, detector.hear(tone(-20f, 0.3) + tone(-70f, 3.0)))
    }

    @Test
    fun aSteadyNoiseBecomesTheBackground() {
        val detector = SoundDetector(SoundSensitivity.Medium)
        detector.hear(tone(-70f, 5.0))

        // A television turned on alerts once, then is what the room sounds like.
        assertEquals(1, detector.hear(tone(-40f, 120.0)))
        assertFalse(detector.isHearing)
        assertEquals(0, detector.hear(tone(-35f, 5.0)), "a little louder than the television isn't enough")
        assertEquals(1, detector.hear(tone(-15f, 2.0)), "a lot louder is")
    }

    @Test
    fun sensitivitySetsHowMuchLouderItMustBe() {
        val sound = tone(-70f, 5.0) + tone(-48f, 2.0) // 22 dB over the room
        assertEquals(1, SoundDetector(SoundSensitivity.High).hear(sound))
        assertEquals(1, SoundDetector(SoundSensitivity.Low).hear(sound))

        val softer = tone(-50f, 5.0) + tone(-40f, 2.0) // 10 dB over the room
        assertEquals(1, SoundDetector(SoundSensitivity.High).hear(softer))
        assertEquals(0, SoundDetector(SoundSensitivity.Medium).hear(softer))
        assertEquals(0, SoundDetector(SoundSensitivity.Low).hear(softer))
    }

    @Test
    fun hissInASilentRoomIsntASound() {
        val detector = SoundDetector(SoundSensitivity.High)
        detector.hear(ByteArray(rate * 2 * 5))

        assertEquals(0, detector.hear(tone(-65f, 2.0)), "far above silence, but still too faint")
    }

    @Test
    fun stereoIsMeasuredLikeMono() {
        val mono = tone(-30f, 1.0)
        val stereo = ByteArray(mono.size * 2).also { both ->
            for (i in 0 until mono.size / 2) {
                for (side in 0..1) {
                    both[4 * i + 2 * side] = mono[2 * i]
                    both[4 * i + 2 * side + 1] = mono[2 * i + 1]
                }
            }
        }
        val detector = SoundDetector(SoundSensitivity.Medium)
        detector.hear(stereo, channels = 2)

        assertEquals(-30f, detector.level, 0.5f)
    }
}
