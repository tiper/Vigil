package io.github.tiper.vigil.rtsp

import kotlin.math.abs

/** The RTSP option that asks a camera to describe its speaker as well as its streams. */
internal const val BACKCHANNEL = "www.onvif.org/ver20/backchannel"

/** The audio track a camera listens on, in the format Vigil sends: G.711 at 8 kHz. */
internal class BackchannelTrack(val control: String?, val payloadType: Int, val encoding: Encoding) {
    enum class Encoding { Pcmu, Pcma }

    companion object {
        /**
         * The first track of [sdp], asked for with [BACKCHANNEL], that takes G.711. [plain] is the
         * description without the option: many cameras mark everything they send `sendonly`, so
         * only a track that the option added is one to send to.
         */
        fun fromSdp(sdp: String, plain: String): BackchannelTrack? {
            val known = mediaSections(plain).mapNotNull(::sdpControl).toSet()
            for (lines in mediaSections(sdp)) {
                if ("a=sendonly" !in lines || !lines.first().startsWith("m=audio")) continue
                val control = sdpControl(lines)
                if (control in known) continue
                val payloadTypes = lines.first().split(' ').drop(3).mapNotNull { it.toIntOrNull() }
                for (payloadType in payloadTypes) {
                    val encoding = lines.firstOrNull { it.startsWith("a=rtpmap:$payloadType ", ignoreCase = true) }
                        ?.substringAfter(' ')?.uppercase()
                        ?: STATIC[payloadType]
                    return when (encoding?.substringBeforeLast("/1")) {
                        "PCMU/8000" -> BackchannelTrack(control, payloadType, Encoding.Pcmu)
                        "PCMA/8000" -> BackchannelTrack(control, payloadType, Encoding.Pcma)
                        else -> continue
                    }
                }
            }
            return null
        }

        private val STATIC = mapOf(0 to "PCMU/8000", 8 to "PCMA/8000")
    }
}

/**
 * [pcm], 8 kHz 16-bit little-endian mono, as [track]'s RTP packets of [PACKET_MS] each. Interleaved,
 * so ready to write to the RTSP connection on [channel].
 */
internal fun backchannelPackets(pcm: ByteArray, track: BackchannelTrack, channel: Int, ssrc: Int): List<ByteArray> {
    val encode: (Int) -> Byte = when (track.encoding) {
        BackchannelTrack.Encoding.Pcmu -> ::ulaw
        BackchannelTrack.Encoding.Pcma -> ::alaw
    }
    val samples = pcm.size / 2
    return (0 until samples step PACKET_SAMPLES).mapIndexed { index, first ->
        val count = minOf(PACKET_SAMPLES, samples - first)
        val size = RTP_HEADER + count
        ByteArray(INTERLEAVED_HEADER + size).also { packet ->
            packet[0] = '$'.code.toByte()
            packet[1] = channel.toByte()
            packet[2] = (size shr 8).toByte()
            packet[3] = size.toByte()
            packet[4] = 0x80.toByte() // RTP version 2
            packet[5] = track.payloadType.toByte()
            packet[6] = (index shr 8).toByte()
            packet[7] = index.toByte()
            for (byte in 0 until 4) {
                packet[8 + byte] = (first shr (24 - 8 * byte)).toByte()
                packet[12 + byte] = (ssrc shr (24 - 8 * byte)).toByte()
            }
            for (sample in 0 until count) {
                val at = (first + sample) * 2
                val value = (pcm[at].toInt() and 0xFF) or (pcm[at + 1].toInt() shl 8)
                packet[INTERLEAVED_HEADER + RTP_HEADER + sample] = encode(value)
            }
        }
    }
}

/** ITU-T G.711 μ-law. */
internal fun ulaw(sample: Int): Byte {
    val sign = if (sample < 0) 0x80 else 0
    val magnitude = minOf(abs(sample), G711_CLIP) + ULAW_BIAS
    val exponent = exponent(magnitude)
    return (sign or (exponent shl 4) or ((magnitude shr (exponent + 3)) and 0x0F)).inv().toByte()
}

/**
 * [pcm], 8 kHz 16-bit little-endian mono, as plain G.711 μ-law bytes — one per sample, no RTP
 * around them. Cameras whose speaker takes an HTTP upload rather than a back channel want it so.
 */
fun ulawBytes(pcm: ByteArray): ByteArray = ByteArray(pcm.size / 2) { sample ->
    ulaw((pcm[sample * 2].toInt() and 0xFF) or (pcm[sample * 2 + 1].toInt() shl 8))
}

/** ITU-T G.711 A-law. */
internal fun alaw(sample: Int): Byte {
    val sign = if (sample < 0) 0 else 0x80
    val magnitude = minOf(abs(sample), G711_CLIP)
    val exponent = exponent(magnitude)
    val code = if (magnitude < 256) magnitude shr 4 else (exponent shl 4) or ((magnitude shr (exponent + 3)) and 0x0F)
    return ((sign or code) xor 0x55).toByte()
}

/** A G.711 μ-law [code] back to a 16-bit sample. */
internal fun ulawToLinear(code: Byte): Short {
    val bits = code.toInt().inv() and 0xFF
    val magnitude = (((bits and 0x0F) shl 3) + ULAW_BIAS shl ((bits shr 4) and 0x07)) - ULAW_BIAS
    return (if (bits and 0x80 != 0) -magnitude else magnitude).toShort()
}

/** G.711's segment for [magnitude]: where its highest bit lies, 8 up to 14 giving 1 up to 7. */
private fun exponent(magnitude: Int): Int {
    var exponent = 7
    while (exponent > 0 && magnitude and (0x80 shl exponent) == 0) exponent--
    return exponent
}

/** How much sound each packet carries, the usual for G.711. */
internal const val PACKET_MS = 20
private const val PACKET_SAMPLES = 8 * PACKET_MS
private const val INTERLEAVED_HEADER = 4
private const val RTP_HEADER = 12
private const val ULAW_BIAS = 0x84
private const val G711_CLIP = 32635
