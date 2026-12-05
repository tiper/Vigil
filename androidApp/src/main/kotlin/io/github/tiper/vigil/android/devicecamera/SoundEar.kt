package io.github.tiper.vigil.android.devicecamera

import io.github.tiper.vigil.domain.model.SoundSensitivity
import io.github.tiper.vigil.domain.motion.SoundDetector

/**
 * The device listening for whoever wants its sound alerts. Viewers each choose how loud a sound must
 * be, so it listens at every sensitivity at once: [tell] hears how many decibels a sound stands above
 * the room when it starts, a baby crying say, and again each time it grows louder past the next
 * sensitivity; `null` once it has stopped.
 */
internal class SoundEar(private val tell: (loudness: Float?) -> Unit) {
    private var detectors = listening()
    private var loudest: SoundSensitivity? = null

    /** The microphone's [size] latest bytes of [pcm], as it records them. */
    @Synchronized
    fun heard(pcm: ByteArray, size: Int) {
        val samples = if (size == pcm.size) pcm else pcm.copyOf(size)
        detectors.values.forEach { it.update(samples, SoundStream.RATE, 1) }
        val hearing = detectors.filterValues { it.isHearing }.keys.maxByOrNull { it.decibels }
        val told = loudest
        when {
            hearing == null -> if (told != null) stopped()
            told == null || hearing.decibels > told.decibels -> {
                loudest = hearing
                tell(hearing.decibels)
            }
        }
    }

    /** No longer listening: whatever was being heard has ended, and the room is learnt again next time. */
    @Synchronized
    fun stop() {
        if (loudest != null) stopped()
        detectors = listening()
    }

    private fun stopped() {
        loudest = null
        tell(null)
    }

    private fun listening() = SoundSensitivity.entries.associateWith { SoundDetector(it) }
}
