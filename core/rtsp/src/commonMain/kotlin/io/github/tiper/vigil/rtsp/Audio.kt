package io.github.tiper.vigil.rtsp

import kotlin.jvm.JvmInline

import io.github.tiper.vigil.video.AudioFormat
import io.github.tiper.vigil.video.VideoFrame

/** Something an RTSP camera sends: a [VideoMedia] or an [AudioFrame]. */
sealed interface RtspMedia

/** A picture. */
class VideoMedia(val frame: VideoFrame) : RtspMedia

/** Sent once [RtspClient.media] starts playing: the sound format to expect, or `null` without sound. */
class MediaTracks(val audio: AudioFormat?) : RtspMedia

/** A piece of the camera's sound. */
class AudioFrame(val format: AudioFormat, val data: ByteArray) : RtspMedia

/** The first audio track of a session description that Vigil can play. */
internal class AudioTrack(val control: String?, val encoding: Encoding, val format: AudioFormat, val aac: AacPacking? = null) {
    enum class Encoding { Pcmu, Pcma, L16, Aac, Opus }

    /** How AAC-hbr packets give each frame's size (RFC 3640). */
    class AacPacking(val sizeLength: Int, val indexLength: Int, val indexDeltaLength: Int)

    companion object {
        fun fromSdp(sdp: String): AudioTrack? {
            for (lines in mediaSections(sdp).filter { it.first().startsWith("m=audio") }) {
                val control = sdpControl(lines)
                for (payloadType in lines.first().split(' ').drop(3).mapNotNull { it.toIntOrNull() }) {
                    track(lines, payloadType, control)?.let { return it }
                }
            }
            return null
        }

        private fun track(lines: List<String>, payloadType: Int, control: String?): AudioTrack? {
            // e.g. "PCMU/8000", "MPEG4-GENERIC/16000/1" or "opus/48000/2"
            val rtpmap = lines.firstOrNull { it.startsWith("a=rtpmap:$payloadType ") }?.substringAfter(' ')?.split('/')
            val name = rtpmap?.getOrNull(0)?.uppercase() ?: STATIC[payloadType] ?: return null
            val rate = rtpmap?.getOrNull(1)?.toIntOrNull() ?: 8000
            val channelCount = rtpmap?.getOrNull(2)?.toIntOrNull()
            if (channelCount != null && channelCount !in 1..MAX_CHANNELS) return null
            val channels = channelCount ?: 1
            val fmtp = lines.firstOrNull { it.startsWith("a=fmtp:$payloadType ") }?.substringAfter(' ')
                ?.split(';')?.mapNotNull { it.trim().split('=', limit = 2).takeIf { kv -> kv.size == 2 } }
                ?.associate { (key, value) -> key.lowercase() to value.trim() }
                .orEmpty()
            return when (name) {
                "PCMU" -> AudioTrack(control, Encoding.Pcmu, AudioFormat.Pcm16(rate, channels))
                "PCMA" -> AudioTrack(control, Encoding.Pcma, AudioFormat.Pcm16(rate, channels))
                "L16" -> AudioTrack(control, Encoding.L16, AudioFormat.Pcm16(rate, channels))
                "OPUS" -> AudioTrack(control, Encoding.Opus, AudioFormat.Opus(channelCount ?: 2))
                "MPEG4-GENERIC" -> {
                    if (fmtp["mode"]?.equals("AAC-hbr", ignoreCase = true) != true) return null
                    val config = fmtp["config"]?.hexToBytes() ?: return null
                    val sizeLength = fmtp["sizelength"]?.toIntOrNull() ?: 13
                    val indexLength = fmtp["indexlength"]?.toIntOrNull() ?: 3
                    val indexDeltaLength = fmtp["indexdeltalength"]?.toIntOrNull() ?: indexLength
                    if (listOf(sizeLength, indexLength, indexDeltaLength).any { it !in 0..MAX_AAC_FIELD }) return null
                    AudioTrack(
                        control,
                        Encoding.Aac,
                        AudioFormat.Aac(rate, channels, config),
                        AacPacking(sizeLength, indexLength, indexDeltaLength),
                    )
                }
                else -> null
            }
        }

        /** 7.1 sound, more than any camera sends, and the most a FLAC frame (the browser's sound) carries. */
        private const val MAX_CHANNELS = 8

        /**
         * The longest AU-header field: as long as the 16-bit length of all the headers. A longer
         * size could read as negative and make the frame's copy throw.
         */
        private const val MAX_AAC_FIELD = 16

        /** Payload types that need no rtpmap. */
        private val STATIC = mapOf(0 to "PCMU", 8 to "PCMA")

        private fun String.hexToBytes(): ByteArray? =
            if (length % 2 != 0) null else runCatching { ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() } }.getOrNull()
    }
}

/** Turns RTP packets of an [AudioTrack] into [AudioFrame]s. Lost packets are just skipped. */
internal class AudioDepacketizer(private val track: AudioTrack) {
    fun push(packet: ByteArray, offset: Int = 0, length: Int = packet.size): List<AudioFrame> {
        val payload = rtpPayload(packet, offset, length)
        if (payload.isEmpty) return emptyList()
        val start = payload.start
        return when (track.encoding) {
            AudioTrack.Encoding.Pcmu -> listOf(pcm(payload.size) { ULAW[packet[start + it].toInt() and 0xFF] })
            AudioTrack.Encoding.Pcma -> listOf(pcm(payload.size) { ALAW[packet[start + it].toInt() and 0xFF] })
            AudioTrack.Encoding.L16 -> listOf(pcm(payload.size / 2) { packet.u16(start + it * 2).toShort() })
            AudioTrack.Encoding.Aac -> aacFrames(packet, payload, checkNotNull(track.aac))
            AudioTrack.Encoding.Opus -> listOf(AudioFrame(track.format, packet.copyOfRange(start, payload.end)))
        }
    }

    private inline fun pcm(samples: Int, sample: (Int) -> Short): AudioFrame {
        val data = ByteArray(samples * 2)
        for (i in 0 until samples) {
            val value = sample(i).toInt()
            data[i * 2] = value.toByte()
            data[i * 2 + 1] = (value shr 8).toByte()
        }
        return AudioFrame(track.format, data)
    }

    /** RFC 3640: a list of AU headers, each giving a frame's size, then the frames one after another. */
    private fun aacFrames(packet: ByteArray, payload: RtpPayload, packing: AudioTrack.AacPacking): List<AudioFrame> {
        if (payload.size < 2) return emptyList()
        val headersBits = packet.u16(payload.start)
        val headers = BitReader(packet, payload.start + 2)
        var data = payload.start + 2 + (headersBits + 7) / 8
        val frames = ArrayList<AudioFrame>(1)
        var read = 0
        while (read + packing.sizeLength <= headersBits) {
            val size = headers.read(packing.sizeLength)
            headers.read(if (frames.isEmpty()) packing.indexLength else packing.indexDeltaLength)
            read += packing.sizeLength + if (frames.isEmpty()) packing.indexLength else packing.indexDeltaLength
            // A frame split across packets (rare for audio) is dropped.
            if (size == 0 || data + size > payload.end) break
            frames += AudioFrame(track.format, packet.copyOfRange(data, data + size))
            data += size
        }
        return frames
    }

    private class BitReader(private val bytes: ByteArray, private val start: Int) {
        private var position = 0

        fun read(bits: Int): Int {
            var value = 0
            repeat(bits) {
                val byte = bytes.getOrNull(start + position / 8)?.toInt() ?: 0
                value = (value shl 1) or ((byte shr (7 - position % 8)) and 1)
                position++
            }
            return value
        }
    }

    private companion object {
        /** G.711 μ-law to 16-bit PCM. */
        val ULAW = ShortArray(256) { byte ->
            val u = byte.inv() and 0xFF
            val magnitude = ((((u and 0x0F) shl 3) + 0x84) shl ((u shr 4) and 7)) - 0x84
            (if (u and 0x80 != 0) -magnitude else magnitude).toShort()
        }

        /** G.711 A-law to 16-bit PCM. */
        val ALAW = ShortArray(256) { byte ->
            val a = byte xor 0x55
            val exponent = (a shr 4) and 7
            val mantissa = (a and 0x0F) shl 4
            val magnitude = if (exponent == 0) mantissa + 8 else (mantissa + 0x108) shl (exponent - 1)
            (if (a and 0x80 != 0) magnitude else -magnitude).toShort()
        }
    }
}

/** Where the payload of the RTP packet of [length] bytes at [offset] lies, after its header, CSRCs and extension and before its padding. */
internal fun rtpPayload(packet: ByteArray, offset: Int, length: Int): RtpPayload {
    if (length < 12 || (packet[offset].toInt() and 0xC0) != 0x80) return RtpPayload.NONE
    val first = packet[offset].toInt()
    var start = offset + 12 + (first and 0x0F) * 4
    var end = offset + length
    if (first and 0x10 != 0) {
        if (start + 4 > end) return RtpPayload.NONE
        start += 4 + packet.u16(start + 2) * 4 // header extension
    }
    if (first and 0x20 != 0) end -= packet[end - 1].toInt() and 0xFF // padding
    return if (start < end) RtpPayload(start, end) else RtpPayload.NONE
}

/** Bytes [start] to [end] of a packet, in one number: there's one for every packet that comes in. */
@JvmInline
internal value class RtpPayload private constructor(private val bounds: Long) {
    constructor(start: Int, end: Int) : this((start.toLong() shl 32) or end.toLong())

    val start: Int get() = (bounds ushr 32).toInt()
    val end: Int get() = bounds.toInt()
    val size: Int get() = end - start
    val isEmpty: Boolean get() = size <= 0

    companion object {
        /** No payload, or no RTP packet. */
        val NONE = RtpPayload(0, 0)
    }
}
