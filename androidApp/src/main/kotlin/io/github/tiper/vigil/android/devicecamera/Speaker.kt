package io.github.tiper.vigil.android.devicecamera

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import kotlinx.coroutines.delay

/**
 * Plays what viewers say out loud, as a camera with a speaker does: 8 kHz 16-bit mono, at the
 * device's media volume. The audio output is only held while someone talks.
 */
internal class Speaker {
    private var track: AudioTrack? = null
    private var heardAt = 0L

    /**
     * From any viewer's connection, as the sound comes in. It doesn't wait for room: the
     * connection goes on reading, and what a full half second of sound has no room for is lost.
     */
    @Synchronized
    fun play(pcm: ShortArray) {
        val track = track ?: open()?.also { track = it } ?: return
        heardAt = SystemClock.elapsedRealtime()
        track.write(pcm, 0, pcm.size, AudioTrack.WRITE_NON_BLOCKING)
    }

    /** Lets the audio output go once nobody has said anything for a moment, until cancelled. */
    suspend fun releaseWhenQuiet(): Nothing {
        try {
            while (true) {
                delay(QUIET_MS)
                synchronized(this) {
                    if (track != null && SystemClock.elapsedRealtime() - heardAt >= QUIET_MS) close()
                }
            }
        } finally {
            synchronized(this) { close() }
        }
    }

    private fun open(): AudioTrack? = try {
        val size = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(size, RATE / 2 * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
            .also { it.play() }
    } catch (_: RuntimeException) {
        // No audio output right now, as in a call: what's said is lost, and the stream goes on.
        null
    }

    private fun close() {
        track?.let {
            runCatching { it.stop() }
            it.release()
        }
        track = null
    }

    private companion object {
        const val RATE = 8_000
        const val QUIET_MS = 2_000L
    }
}
