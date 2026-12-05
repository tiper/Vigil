package io.github.tiper.vigil.domain.motion

import io.github.tiper.vigil.domain.model.SoundSensitivity
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Listens for sound that stands out from what a camera usually hears: a baby crying, a dog
 * barking, a door. It measures the sound a tenth of a second at a time and keeps a background
 * level that falls to a quiet room at once but rises only over a minute or so, so a fridge, a fan or
 * a television left on becomes the background instead of alerting all evening.
 *
 * A sound counts once half a second of the last two stands above the background by
 * [sensitivity]: a cry or a bark does, a single knock or click doesn't.
 */
class SoundDetector(private val sensitivity: SoundSensitivity) {
    private var background: Float? = null
    private val recent = BooleanArray(WINDOWS_HEARD)
    private var next = 0
    private var loudCount = 0

    private var sum = 0.0
    private var counted = 0

    /** Whether something is being heard now. */
    var isHearing: Boolean = false
        private set

    /** The latest tenth of a second's level, in decibels below full scale. */
    var level: Float = SILENCE
        private set

    /**
     * Adds [pcm]: 16-bit signed little-endian samples, channels interleaved, as [sampleRate] a second
     * for each of [channels].
     *
     * @return whether a sound started with these samples.
     */
    fun update(pcm: ByteArray, sampleRate: Int, channels: Int): Boolean {
        val window = sampleRate * channels / WINDOWS_PER_SECOND
        if (window <= 0) return false
        var started = false
        var at = 0
        while (at + 1 < pcm.size) {
            val sample = ((pcm[at].toInt() and 0xFF) or (pcm[at + 1].toInt() shl 8)).toDouble()
            sum += sample * sample
            counted++
            at += 2
            if (counted >= window) {
                started = measured(decibels(sqrt(sum / counted))) || started
                sum = 0.0
                counted = 0
            }
        }
        return started
    }

    private fun measured(decibels: Float): Boolean {
        level = decibels
        val floor = background
        val loud = floor != null && decibels >= MIN_LOUD && decibels - floor >= sensitivity.decibels
        background = when {
            floor == null -> decibels
            // Quiet comes back at once: the room is never quieter than it sounds.
            decibels < floor -> floor + (decibels - floor) * FALL
            else -> floor + (decibels - floor) * RISE
        }

        if (recent[next]) loudCount--
        recent[next] = loud
        if (loud) loudCount++
        next = (next + 1) % WINDOWS_HEARD

        val hearing = if (isHearing) loudCount > 0 else loudCount >= WINDOWS_TO_COUNT
        val started = hearing && !isHearing
        isHearing = hearing
        return started
    }

    private fun decibels(rms: Double): Float = if (rms < 1.0) SILENCE else (20 * log10(rms / FULL_SCALE)).toFloat().coerceAtLeast(SILENCE)

    companion object {
        const val WINDOWS_PER_SECOND = 10

        /** Two seconds of windows, of which [WINDOWS_TO_COUNT] must be loud. */
        const val WINDOWS_HEARD = 20
        const val WINDOWS_TO_COUNT = 5

        /** How far the background moves towards each window: at once down, over about a minute up. */
        const val FALL = 0.5f
        const val RISE = 1f / (60 * WINDOWS_PER_SECOND)

        /** Below this a sound is too faint to matter, however quiet the room: a near-silent room's hiss mustn't alert. */
        const val MIN_LOUD = -55f

        const val SILENCE = -96f
        private const val FULL_SCALE = 32768.0
    }
}
