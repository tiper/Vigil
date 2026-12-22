package io.github.tiper.vigil.rtsp

import io.github.tiper.vigil.video.HevcNal
import io.github.tiper.vigil.video.NalType
import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.VideoFrame
import io.github.tiper.vigil.video.isKeyframe
import io.github.tiper.vigil.video.isParameterSet
import io.github.tiper.vigil.video.isPicture
import io.github.tiper.vigil.video.typeOf
import kotlinx.io.Buffer
import kotlinx.io.readByteArray

/**
 * Rebuilds frames from RTP packets: H.264 (RFC 6184: single NAL units, STAP-A and FU-A) or H.265
 * (RFC 7798: single NAL units, aggregation and fragmentation units). Emits nothing until the
 * first keyframe with known parameter sets, and after a lost packet waits for the next keyframe
 * rather than handing a decoder a broken picture. A picture too large to hold is dropped the same way.
 *
 * @param parameterSets any the session description already gave (VPS, SPS, PPS).
 */
internal class VideoDepacketizer(private val codec: VideoCodec = VideoCodec.H264, parameterSets: List<ByteArray> = emptyList()) {
    /**
     * The newest parameter sets of each type: a stream can use several PPS. They count towards the
     * picture they came in, so each type holds at most one picture's worth.
     */
    private val known = parameterSets.groupBy(codec::typeOf).toMutableMap()
    private val nals = ArrayList<ByteArray>()
    private var fragment: Buffer? = null

    /** The bytes collected for the picture so far, its unfinished fragment included. */
    private var collected = 0
    private var frameTimestamp: Long? = null
    private var lastRtpTimestamp: Long? = null
    private var unwrapped = 0L
    private var lastSequence = -1
    private var waitingForKeyframe = true

    /** The timestamp of a picture a lost packet spoiled, which no part of is worth showing. */
    private var broken: Long? = null

    /** Feeds the RTP packet of [length] bytes at [offset]; returns the frames it completes (usually none or one). */
    fun push(packet: ByteArray, offset: Int = 0, length: Int = packet.size): List<VideoFrame> {
        val payload = rtpPayload(packet, offset, length)
        if (payload.isEmpty) return emptyList()
        val sequence = packet.u16(offset + 2)
        val timestamp = unwrap(packet.u32(offset + 4))
        if (lastSequence >= 0 && sequence != (lastSequence + 1) and 0xFFFF) {
            // A gap: whatever we're building is incomplete, and so is the picture this packet
            // belongs to. Dropping what's collected isn't enough, because a picture cut into
            // slices has a NAL unit per slice: those still to come arrive whole and look like a
            // keyframe in their own right, which a decoder would draw as the slices it was given
            // over a green nothing. The whole picture goes, and the wait is for the next keyframe.
            frameTimestamp = null
            spoil(timestamp)
        }
        lastSequence = sequence

        // A frame without a marker ends when the next one starts.
        val unmarked = if (frameTimestamp != null && timestamp != frameTimestamp) finishFrame() else null
        frameTimestamp = timestamp

        when (codec) {
            VideoCodec.H264 -> unpackH264(packet, payload.start, payload.end)
            VideoCodec.H265 -> unpackH265(packet, payload.start, payload.end)
        }
        val marked = if (packet[offset + 1].toInt() and 0x80 != 0) finishFrame() else null // marker: last packet of the frame
        return when {
            unmarked == null -> marked?.let(::listOf) ?: emptyList()
            marked == null -> listOf(unmarked)
            else -> listOf(unmarked, marked)
        }
    }

    private fun unpackH264(packet: ByteArray, offset: Int, end: Int) {
        when (packet[offset].toInt() and 0x1F) {
            in 1..23 -> keep(packet, offset, end)
            NalType.STAP_A -> aggregated(packet, offset + 1, end)
            NalType.FU_A -> if (offset + 2 <= end) {
                val header = packet[offset + 1].toInt()
                fragmented(packet, header, offset + 2, end) {
                    writeByte(((packet[offset].toInt() and 0xE0) or (header and 0x1F)).toByte())
                }
            }
        }
    }

    private fun unpackH265(packet: ByteArray, offset: Int, end: Int) {
        if (offset + 2 > end) return
        when ((packet[offset].toInt() shr 1) and 0x3F) {
            HevcNal.AGGREGATION -> aggregated(packet, offset + 2, end)
            HevcNal.FRAGMENT -> if (offset + 3 <= end) {
                val header = packet[offset + 2].toInt()
                fragmented(packet, header, offset + 3, end) {
                    // The NAL header: the payload header's, with the fragment's type.
                    writeByte(((packet[offset].toInt() and 0x81) or ((header and 0x3F) shl 1)).toByte())
                    writeByte(packet[offset + 1])
                }
            }
            in 0..47 -> keep(packet, offset, end)
        }
    }

    /** NAL units one after another, each after a 16-bit size. */
    private fun aggregated(packet: ByteArray, from: Int, end: Int) {
        var i = from
        while (i + 2 <= end) {
            val size = packet.u16(i)
            if (i + 2 + size > end) break
            if (size > 0) keep(packet, i + 2, i + 2 + size)
            i += 2 + size
        }
    }

    /** A piece of one NAL unit; [header] has the start and end bits, [nalHeader] writes the unit's header. */
    private inline fun fragmented(packet: ByteArray, header: Int, from: Int, end: Int, nalHeader: Buffer.() -> Unit) {
        if (header and 0x80 != 0) fragment = Buffer().apply(nalHeader).takeIf { claim(it.size.toInt()) }
        val unit = fragment ?: return
        if (!claim(end - from)) return
        unit.write(packet, from, end)
        if (header and 0x40 != 0) {
            nals += unit.readByteArray()
            fragment = null
        }
    }

    /** Keeps the NAL unit from [from] to [end], if the picture has room for it. */
    private fun keep(packet: ByteArray, from: Int, end: Int) {
        if (claim(end - from)) nals += packet.copyOfRange(from, end)
    }

    /**
     * Counts [bytes] more towards the picture; false when that takes it past the limits, and the
     * picture goes the way one with a lost packet does. A camera that never ends one would fill the memory.
     */
    private fun claim(bytes: Int): Boolean {
        collected += bytes
        if (collected <= MAX_PICTURE_BYTES && nals.size < MAX_PICTURE_NALS) return true
        frameTimestamp?.let(::spoil)
        return false
    }

    /** Throws away what's collected of the picture at [timestamp], and waits for the next keyframe. */
    private fun spoil(timestamp: Long) {
        nals.clear()
        fragment = null
        collected = 0
        waitingForKeyframe = true
        broken = timestamp
    }

    private fun finishFrame(): VideoFrame? {
        val timestamp = frameTimestamp
        fragment = null
        collected = 0
        frameTimestamp = null
        if (timestamp == null || nals.isEmpty()) return null
        try {
            return frame(timestamp)
        } finally {
            nals.clear()
        }
    }

    /** The frame [nals] make, in one look at them: there's one for every picture that comes in. */
    private fun frame(timestamp: Long): VideoFrame? {
        // The newest of each type replace those before, all of that type together.
        var sets: MutableMap<Int, MutableList<ByteArray>>? = null
        var keyframe = false
        var hasPicture = false
        var others = 0
        for (nal in nals) {
            if (codec.isParameterSet(nal)) {
                val all = sets ?: HashMap<Int, MutableList<ByteArray>>().also { sets = it }
                all.getOrPut(codec.typeOf(nal)) { ArrayList(1) } += nal
                continue
            }
            others++
            if (codec.isKeyframe(nal)) keyframe = true
            if (codec.isPicture(nal)) hasPicture = true
        }
        // Parameter sets arrive whole or not at all, so a spoiled picture's are still worth keeping.
        sets?.let(known::putAll)
        if (timestamp == broken) return null
        if (keyframe) waitingForKeyframe = false
        val needed = if (codec == VideoCodec.H264) H264_SETS else H265_SETS
        var setCount = 0
        for (type in needed) setCount += known[type]?.size ?: return null
        if (waitingForKeyframe || !hasPicture) return null
        val units = ArrayList<ByteArray>(others + if (keyframe) setCount else 0)
        if (keyframe) for (type in needed) units += known.getValue(type)
        for (nal in nals) if (!codec.isParameterSet(nal)) units += nal
        return VideoFrame(units, timestamp, keyframe, codec)
    }

    private fun unwrap(rtpTimestamp: Long): Long {
        val last = lastRtpTimestamp
        if (last != null) {
            // The 32-bit difference, read as signed, so wrap-around and small reorderings both work.
            unwrapped += ((rtpTimestamp - last).toInt()).toLong()
        }
        lastRtpTimestamp = rtpTimestamp
        return unwrapped
    }

    private companion object {
        val H264_SETS = intArrayOf(NalType.SPS, NalType.PPS)
        val H265_SETS = intArrayOf(HevcNal.VPS, HevcNal.SPS, HevcNal.PPS)

        /** Well past a 4K camera's largest keyframe. */
        const val MAX_PICTURE_BYTES = 8 * 1024 * 1024

        /** Room for an 8 MB picture cut into slices that each fit a packet; it stops tiny units piling up. */
        const val MAX_PICTURE_NALS = 16 * 1024
    }
}

internal fun ByteArray.u16(at: Int): Int = (this[at].toInt() and 0xFF shl 8) or (this[at + 1].toInt() and 0xFF)

internal fun ByteArray.u32(at: Int): Long = (u16(at).toLong() shl 16) or u16(at + 2).toLong()
