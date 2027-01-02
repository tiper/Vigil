package io.github.tiper.vigil.video


/** The video encodings Vigil decodes itself. */
enum class VideoCodec { H264, H265 }

/**
 * One picture: its NAL units, without start codes. Keyframes always carry the stream's parameter
 * sets first (SPS and PPS; for H.265, VPS too), so a decoder can start from any of them.
 *
 * @param timestamp presentation time on the 90 kHz RTP clock, increasing (no wrap-around).
 */
class VideoFrame(val nals: List<ByteArray>, val timestamp: Long, val isKeyframe: Boolean, val codec: VideoCodec = VideoCodec.H264) {
    val vps: ByteArray? get() = if (codec == VideoCodec.H265) nals.firstOrNull { codec.typeOf(it) == HevcNal.VPS } else null
    val sps: ByteArray? get() = nals.firstOrNull { codec.typeOf(it) == codec.sps }
    val pps: ByteArray? get() = nals.firstOrNull { codec.typeOf(it) == codec.pps }

    /** What a decoder needs before the first picture, in order: [vps] (H.265), [sps], [pps]; `null` if any is missing. */
    val parameterSets: List<ByteArray>?
        get() = when (codec) {
            VideoCodec.H264 -> listOf(sps ?: return null, pps ?: return null)
            VideoCodec.H265 -> listOf(vps ?: return null, sps ?: return null, pps ?: return null)
        }

    /** How many bytes [writeAnnexB] writes. */
    val annexBSize: Int get() = nals.sumOf { it.size + START_CODE.size }

    /**
     * The whole frame, each NAL unit after a start code, as FFmpeg and MediaCodec take it. Piece by
     * piece: writing into a decoder's own buffer needs no copy of the frame first.
     */
    fun writeAnnexB(write: (ByteArray) -> Unit) {
        for (nal in nals) {
            write(START_CODE)
            write(nal)
        }
    }

    /** How many bytes [writeLengthPrefixed] writes. */
    val lengthPrefixedSize: Int get() = nals.sumOf { if (codec.isPicture(it)) it.size + 4 else 0 }

    /**
     * The picture data alone, each NAL unit after its 4-byte length, as MP4 and VideoToolbox take it.
     * Piece by piece, like [writeAnnexB]; the length's array is reused, so [write] must use it before returning.
     */
    fun writeLengthPrefixed(write: (ByteArray) -> Unit) {
        val length = ByteArray(4)
        for (nal in nals) {
            if (!codec.isPicture(nal)) continue
            for (i in 0..3) length[i] = (nal.size ushr (24 - 8 * i)).toByte()
            write(length)
            write(nal)
        }
    }

    /** What [writeLengthPrefixed] writes, in one array. */
    fun lengthPrefixed(): ByteArray {
        val out = ByteArray(lengthPrefixedSize)
        var at = 0
        writeLengthPrefixed {
            it.copyInto(out, at)
            at += it.size
        }
        return out
    }
}

private val START_CODE = byteArrayOf(0, 0, 0, 1)

/** H.264 NAL unit types that matter here. */
object NalType {
    const val SLICE = 1
    const val IDR = 5
    const val SPS = 7
    const val PPS = 8
    const val STAP_A = 24
    const val FU_A = 28
}

/** H.265 NAL unit types that matter here (RFC 7798 for the RTP ones). */
object HevcNal {
    /** Types up to this one carry picture data. */
    const val LAST_PICTURE = 31
    const val FIRST_KEYFRAME = 16 // BLA, IDR and CRA pictures, through 21
    const val LAST_KEYFRAME = 21
    const val VPS = 32
    const val SPS = 33
    const val PPS = 34
    const val AGGREGATION = 48
    const val FRAGMENT = 49
}

/** The H.264 type of this NAL unit, or -1 if it's empty, as one in a damaged recording can be. */
val ByteArray.nalType: Int get() = if (isEmpty()) -1 else this[0].toInt() and 0x1F

/** The H.265 type of this NAL unit, or -1 if it's empty. */
val ByteArray.hevcNalType: Int get() = if (isEmpty()) -1 else (this[0].toInt() shr 1) and 0x3F

fun VideoCodec.typeOf(nal: ByteArray): Int = if (this == VideoCodec.H264) nal.nalType else nal.hevcNalType

val VideoCodec.sps: Int get() = if (this == VideoCodec.H264) NalType.SPS else HevcNal.SPS

val VideoCodec.pps: Int get() = if (this == VideoCodec.H264) NalType.PPS else HevcNal.PPS

fun VideoCodec.isParameterSet(nal: ByteArray): Boolean = when (this) {
    VideoCodec.H264 -> nal.nalType == NalType.SPS || nal.nalType == NalType.PPS
    VideoCodec.H265 -> nal.hevcNalType in HevcNal.VPS..HevcNal.PPS
}

fun VideoCodec.isPicture(nal: ByteArray): Boolean = when (this) {
    VideoCodec.H264 -> nal.nalType in NalType.SLICE..NalType.IDR
    VideoCodec.H265 -> nal.hevcNalType in 0..HevcNal.LAST_PICTURE
}

fun VideoCodec.isKeyframe(nal: ByteArray): Boolean = when (this) {
    VideoCodec.H264 -> nal.nalType == NalType.IDR
    VideoCodec.H265 -> nal.hevcNalType in HevcNal.FIRST_KEYFRAME..HevcNal.LAST_KEYFRAME
}

/**
 * The NAL units in [length] bytes of [stream] from [offset], as encoders write them: each after
 * a start code of three or four bytes ([VideoFrame.writeAnnexB] the other way round).
 */
fun splitAnnexB(stream: ByteArray, offset: Int = 0, length: Int = stream.size - offset): List<ByteArray> {
    val end = offset + length
    val nals = ArrayList<ByteArray>(2)
    var start = -1
    var i = offset
    while (i + 3 <= end) {
        if (stream[i].toInt() == 0 && stream[i + 1].toInt() == 0 && stream[i + 2].toInt() == 1) {
            // A fourth zero before the start code belongs to it, not to the unit before.
            if (start >= 0) nals += stream.copyOfRange(start, if (i > start && stream[i - 1].toInt() == 0) i - 1 else i)
            start = i + 3
            i += 3
        } else {
            i++
        }
    }
    if (start in 0 until end) nals += stream.copyOfRange(start, end)
    return nals
}
