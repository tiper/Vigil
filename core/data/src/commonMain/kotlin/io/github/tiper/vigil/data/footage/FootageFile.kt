package io.github.tiper.vigil.data.footage

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.FootageItem
import io.github.tiper.vigil.video.AudioFormat
import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.VideoFrame
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.io.Sink
import kotlinx.io.Source
import kotlinx.io.readByteArray

/**
 * How a segment of footage is kept: what the camera sent, piece after piece, each with the time
 * it arrived. Nothing needs writing at the end, so a segment cut off by a crash or a full disk
 * plays up to its last whole piece, and one still being recorded can be played as it grows.
 *
 * After the [MAGIC] and [VERSION], each piece is its kind (1 byte), milliseconds since the
 * segment started (4), its length (4), then:
 * - video: flags (1: keyframe, 2: H.265), the frame's 90 kHz timestamp (8), and each NAL unit after its length (4);
 * - picture: the JPEG;
 * - sound: its encoding (1), sample rate (4), channels (1), the decoder's configuration after its length (2), and the samples.
 */
internal object FootageFile {
    private const val MAGIC = 0x5647_4C46 // "VGLF"
    private const val VERSION = 1
    const val HEADER_BYTES = 5L

    private const val VIDEO = 1
    private const val PICTURE = 2
    private const val SOUND = 3

    private const val KEYFRAME = 1
    private const val H265 = 2

    private const val PCM = 0
    private const val AAC = 1
    private const val OPUS = 2

    /** An AAC configuration is a few bytes; a longer one would be written again with every sound. */
    const val MAX_AAC_CONFIG_BYTES = 64

    /** Kind, time and length. */
    private const val PIECE_HEADER_BYTES = 9L

    /** Longer than any piece a camera sends: a length past this is a damaged file. */
    private const val MAX_PIECE_BYTES = 64 * 1024 * 1024

    /** A place playing can start: a keyframe or a picture, [offset] bytes into the file. */
    class Start(val at: Duration, val offset: Long)

    /** What a pass over a file finds without reading its pictures. */
    class Contents(val starts: List<Start>, val duration: Duration, val pieces: Int)

    fun writeHeader(sink: Sink) {
        sink.writeInt(MAGIC)
        sink.writeByte(VERSION.toByte())
    }

    /** @return whether [source] is footage this version reads. */
    fun readHeader(source: Source): Boolean =
        source.request(HEADER_BYTES) && source.readInt() == MAGIC && source.readByte().toInt() == VERSION

    /** @return whether [item] was written: a sound with an absurd configuration isn't. */
    fun write(sink: Sink, item: FootageItem): Boolean {
        if (item is FootageItem.Sound && item.chunk.format.config.size > MAX_AAC_CONFIG_BYTES) return false
        sink.writeByte(
            when (item) {
                is FootageItem.Video -> VIDEO
                is FootageItem.Picture -> PICTURE
                is FootageItem.Sound -> SOUND
            }.toByte(),
        )
        sink.writeInt(item.at.inWholeMilliseconds.coerceIn(0, Int.MAX_VALUE.toLong()).toInt())
        when (item) {
            is FootageItem.Video -> {
                val frame = item.frame
                sink.writeInt(1 + 8 + frame.nals.sumOf { it.size + 4 })
                sink.writeByte(((if (frame.isKeyframe) KEYFRAME else 0) or (if (frame.codec == VideoCodec.H265) H265 else 0)).toByte())
                sink.writeLong(frame.timestamp)
                for (nal in frame.nals) {
                    sink.writeInt(nal.size)
                    sink.write(nal)
                }
            }
            is FootageItem.Picture -> {
                sink.writeInt(item.jpeg.size)
                sink.write(item.jpeg)
            }
            is FootageItem.Sound -> {
                val format = item.chunk.format
                val config = format.config
                sink.writeInt(1 + 4 + 1 + 2 + config.size + item.chunk.data.size)
                sink.writeByte(
                    when (format) {
                        is AudioFormat.Pcm16 -> PCM
                        is AudioFormat.Aac -> AAC
                        is AudioFormat.Opus -> OPUS
                    }.toByte(),
                )
                sink.writeInt(format.sampleRate)
                sink.writeByte(format.channels.toByte())
                sink.writeShort(config.size.toShort())
                sink.write(config)
                sink.write(item.chunk.data)
            }
        }
        return true
    }

    /** The next piece; `null` at the end, which is also where a piece was cut short. */
    fun read(source: Source): FootageItem? {
        while (true) {
            if (!source.request(PIECE_HEADER_BYTES)) return null
            val kind = source.readByte().toInt()
            val at = source.readInt().milliseconds
            val length = source.readInt()
            if (length !in 0..MAX_PIECE_BYTES || !source.request(length.toLong())) return null
            when (kind) {
                VIDEO -> {
                    val flags = source.readByte().toInt()
                    val timestamp = source.readLong()
                    val nals = ArrayList<ByteArray>()
                    var left = length - 9
                    while (left >= 4) {
                        val size = source.readInt()
                        if (size !in 0..left - 4) return null
                        nals += source.readByteArray(size)
                        left -= size + 4
                    }
                    val codec = if (flags and H265 != 0) VideoCodec.H265 else VideoCodec.H264
                    return FootageItem.Video(at, VideoFrame(nals, timestamp, flags and KEYFRAME != 0, codec))
                }
                PICTURE -> return FootageItem.Picture(at, source.readByteArray(length))
                SOUND -> {
                    val encoding = source.readByte().toInt()
                    val sampleRate = source.readInt()
                    val channels = source.readByte().toInt()
                    val configSize = source.readShort().toInt() and 0xFFFF
                    if (configSize > length - 8) return null
                    val config = source.readByteArray(configSize)
                    val data = source.readByteArray(length - 8 - configSize)
                    val format = when (encoding) {
                        PCM -> AudioFormat.Pcm16(sampleRate, channels)
                        AAC -> AudioFormat.Aac(sampleRate, channels, config)
                        OPUS -> AudioFormat.Opus(channels)
                        else -> continue
                    }
                    return FootageItem.Sound(at, AudioChunk(format, data))
                }
                // A kind a later version added.
                else -> source.skip(length.toLong())
            }
        }
    }

    private val NO_CONFIG = ByteArray(0)

    private val AudioFormat.config: ByteArray get() = (this as? AudioFormat.Aac)?.config ?: NO_CONFIG

    /** Goes over a whole file, after its header, noting where playing can start and how long it lasts. */
    fun scan(source: Source): Contents {
        val starts = ArrayList<Start>()
        var offset = HEADER_BYTES
        var last = Duration.ZERO
        var pieces = 0
        while (source.request(PIECE_HEADER_BYTES)) {
            val kind = source.readByte().toInt()
            val at = source.readInt().milliseconds
            val length = source.readInt()
            if (length !in 0..MAX_PIECE_BYTES || !source.request(length.toLong())) break
            val clean = when (kind) {
                VIDEO -> length > 0 && source.peek().readByte().toInt() and KEYFRAME != 0
                PICTURE -> true
                else -> false
            }
            source.skip(length.toLong())
            if (clean) starts += Start(at, offset)
            offset += PIECE_HEADER_BYTES + length
            last = at
            pieces++
        }
        return Contents(starts, last, pieces)
    }
}
