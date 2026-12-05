package io.github.tiper.vigil.rtsp.server

import io.github.tiper.vigil.video.NalType

/**
 * Packs one track into RTP for a viewer, each packet framed for the RTSP connection it travels on
 * (`$`, channel, length). Times are in microseconds since 1970, the same clock for every track, so
 * that viewers can line sound up with the picture.
 *
 * @param clockRate what the track counts time in: 90 kHz for video, the sample rate for sound.
 */
internal class RtpPacketizer(private val payloadType: Int, private val clockRate: Int, private val ssrc: Int, private var sequence: Int) {
    private var packets = 0
    private var bytes = 0

    /** One picture's NAL units (RFC 6184, packetization mode 1): whole where they fit, in pieces (FU-A) where they don't. */
    fun h264(channel: Int, nals: List<ByteArray>, timeUs: Long): ByteArray {
        val out = ByteArray(nals.sumOf { size(it) })
        var at = 0
        nals.forEachIndexed { index, nal ->
            val last = index == nals.lastIndex
            if (nal.size <= MAX_PAYLOAD) {
                at = header(out, at, channel, nal.size, timeUs, marker = last)
                nal.copyInto(out, at)
                at += nal.size
                return@forEachIndexed
            }
            var from = 1
            while (from < nal.size) {
                val count = minOf(MAX_PAYLOAD - 2, nal.size - from)
                val end = from + count == nal.size
                at = header(out, at, channel, count + 2, timeUs, marker = last && end)
                out[at++] = ((nal[0].toInt() and 0xE0) or NalType.FU_A).toByte()
                out[at++] = ((nal[0].toInt() and 0x1F) or (if (from == 1) 0x80 else 0) or (if (end) 0x40 else 0)).toByte()
                nal.copyInto(out, at, from, from + count)
                at += count
                from += count
            }
        }
        return out
    }

    /** One AAC frame (RFC 3640, AAC-hbr): its size in 13 bits, then the frame. */
    fun aac(channel: Int, frame: ByteArray, timeUs: Long): ByteArray {
        val out = ByteArray(FRAMING + RTP_HEADER + 4 + frame.size)
        var at = header(out, 0, channel, 4 + frame.size, timeUs, marker = true)
        out[at++] = 0
        out[at++] = 16 // one AU header, 16 bits long
        out[at++] = (frame.size shr 5).toByte()
        out[at++] = (frame.size shl 3).toByte()
        frame.copyInto(out, at)
        return out
    }

    /** An RTCP sender report: what [timeUs] is on this track's clock, which is how viewers line tracks up. */
    fun senderReport(channel: Int, timeUs: Long): ByteArray {
        val out = ByteArray(FRAMING + 28)
        out[0] = '$'.code.toByte()
        out[1] = channel.toByte()
        out.put16(2, 28)
        out[4] = 0x80.toByte()
        out[5] = 200.toByte()
        out.put16(6, 6) // length in 32-bit words, minus one
        out.put32(8, ssrc)
        out.put32(12, (timeUs / 1_000_000 + NTP_EPOCH).toInt())
        out.put32(16, ((timeUs % 1_000_000 shl 32) / 1_000_000).toInt())
        out.put32(20, timestamp(timeUs))
        out.put32(24, packets)
        out.put32(28, bytes)
        return out
    }

    private fun size(nal: ByteArray): Int {
        if (nal.size <= MAX_PAYLOAD) return FRAMING + RTP_HEADER + nal.size
        val pieces = (nal.size - 1 + MAX_PAYLOAD - 3) / (MAX_PAYLOAD - 2)
        return pieces * (FRAMING + RTP_HEADER + 2) + nal.size - 1
    }

    /** Writes the framing and RTP header of a packet with [payload] bytes at [at]; returns where the payload goes. */
    private fun header(out: ByteArray, at: Int, channel: Int, payload: Int, timeUs: Long, marker: Boolean): Int {
        out[at] = '$'.code.toByte()
        out[at + 1] = channel.toByte()
        out.put16(at + 2, RTP_HEADER + payload)
        out[at + 4] = 0x80.toByte()
        out[at + 5] = ((if (marker) 0x80 else 0) or payloadType).toByte()
        out.put16(at + 6, sequence++ and 0xFFFF)
        out.put32(at + 8, timestamp(timeUs))
        out.put32(at + 12, ssrc)
        packets++
        bytes += payload
        return at + FRAMING + RTP_HEADER
    }

    /** [timeUs] on the track's clock, as far as 32 bits go. Seconds and the rest apart: together they overflow. */
    private fun timestamp(timeUs: Long): Int =
        (timeUs / 1_000_000 * clockRate + timeUs % 1_000_000 * clockRate / 1_000_000).toInt()

    private fun ByteArray.put16(at: Int, value: Int) {
        this[at] = (value shr 8).toByte()
        this[at + 1] = value.toByte()
    }

    private fun ByteArray.put32(at: Int, value: Int) {
        put16(at, value ushr 16)
        put16(at + 2, value)
    }

    private companion object {
        const val FRAMING = 4
        const val RTP_HEADER = 12

        /** Small enough for one Ethernet frame, for viewers that pass packets on as they are. */
        const val MAX_PAYLOAD = 1400

        /** Seconds from 1900, where NTP starts counting, to 1970. */
        const val NTP_EPOCH = 2_208_988_800L
    }
}
