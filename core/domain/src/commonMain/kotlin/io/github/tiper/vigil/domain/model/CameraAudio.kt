package io.github.tiper.vigil.domain.model

import io.github.tiper.vigil.video.AudioFormat

/** A piece of a camera's sound, ready for a player. */
class AudioChunk(val format: AudioFormat, val data: ByteArray)

/** How to play a clip of [SPEAKER_CLIP] sound out of a camera. */
sealed interface CameraSpeaker {
    /** ONVIF's audio back channel, on the camera's RTSP stream: the standard way, on any brand. */
    data class Backchannel(val url: String) : CameraSpeaker

    /** The `speaker.sh` of yi-hack firmware, with [url] the camera's web interface. */
    data class YiHack(val url: String) : CameraSpeaker

    /**
     * Hikvision's ISAPI two-way audio, which its cameras, NVRs and door panels have instead of a
     * back channel. [url] is the camera's web interface and [channel] the audio channel it listed.
     */
    data class Isapi(val url: String, val channel: String) : CameraSpeaker
}

/** How loud what the user says plays on a camera's speaker, as a multiple of the clip brought up to full. */
enum class TalkLoudness(val gain: Float) {
    Quiet(0.35f),
    Normal(1f),

    /** Past [Normal] the loudest parts clip, which is louder but rougher. */
    Loud(2.5f),
    Max(5f),
}

/** What Vigil records for a camera's speaker: 8 kHz, 16 bit, mono, which any of them can be given. */
val SPEAKER_CLIP = AudioFormat.Pcm16(sampleRate = 8000, channels = 1)

/** The longest clip, in bytes: 12 seconds. Yi cameras answer only once it's played, which must beat the HTTP timeout. */
const val MAX_SPEAKER_CLIP_BYTES = 8000 * 2 * 12
