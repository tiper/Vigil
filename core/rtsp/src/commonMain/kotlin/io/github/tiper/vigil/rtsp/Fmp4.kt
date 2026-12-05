package io.github.tiper.vigil.rtsp

import io.github.tiper.vigil.video.AudioFormat
import io.github.tiper.vigil.video.HevcSps
import io.github.tiper.vigil.video.SpsInfo
import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.VideoFrame
import io.github.tiper.vigil.video.pictureSize
import kotlinx.io.Buffer
import kotlinx.io.readByteArray
import kotlinx.io.writeString

/**
 * Fragmented MP4 (ISO BMFF) for H.264 or H.265, optionally with sound: an initialisation segment, then
 * one fragment per frame. Media Source Extensions play it as it arrives. Video times are on the
 * 90 kHz RTP clock, sound times in samples.
 *
 * Sound is track 2: AAC as it came, PCM as uncompressed FLAC, which browsers play where they
 * won't play raw PCM.
 */
object Fmp4 {
    const val TIMESCALE = 90_000
    private const val VIDEO = 1
    private const val SOUND = 2

    /**
     * The `codecs` parameter for `addSourceBuffer`, e.g. `avc1.42c01f,mp4a.40.2`.
     *
     * @param parameterSets a keyframe's, as [VideoFrame.parameterSets] gives them.
     */
    fun codecs(codec: VideoCodec, parameterSets: List<ByteArray>, audio: AudioFormat?): String = when (codec) {
        VideoCodec.H264 -> SpsInfo.codecString(parameterSets[0])
        VideoCodec.H265 -> HevcSps.parse(parameterSets[1]).codecString
    } + when (audio) {
        null -> ""
        is AudioFormat.Aac -> ",mp4a.40." + ((audio.config.firstOrNull()?.toInt() ?: 0x10) shr 3 and 0x1F)
        is AudioFormat.Pcm16 -> ",flac"
        is AudioFormat.Opus -> ",opus"
    }

    /**
     * The `avc1` or `hvc1` box describing a stream, for any MP4 or QuickTime file.
     *
     * @param parameterSets a keyframe's, as [VideoFrame.parameterSets] gives them.
     */
    fun videoSampleEntry(codec: VideoCodec, parameterSets: List<ByteArray>): ByteArray {
        val (width, height) = pictureSize(codec, parameterSets[parameterSets.size - 2])
        val configuration = when (codec) {
            VideoCodec.H264 -> {
                val (sps, pps) = parameterSets
                box("avcC") {
                    u8(1)
                    write(sps, 1, 4) // profile, compatibility, level
                    u8(0xFF) // 4-byte NAL lengths
                    u8(0xE1) // one SPS
                    u16(sps.size)
                    write(sps)
                    u8(1) // one PPS
                    u16(pps.size)
                    write(pps)
                }
            }
            VideoCodec.H265 -> {
                val (vps, sps, pps) = parameterSets
                box("hvcC") { write(HevcSps.parse(sps).decoderConfiguration(vps, sps, pps)) }
            }
        }
        return box(if (codec == VideoCodec.H264) "avc1" else "hvc1") {
            write(ByteArray(6))
            u16(1) // data reference index
            write(ByteArray(16))
            u16(width)
            u16(height)
            writeInt(0x480000) // 72 dpi
            writeInt(0x480000)
            writeInt(0)
            u16(1) // frame count
            write(ByteArray(32)) // compressor name
            u16(0x18) // depth
            u16(0xFFFF)
            write(configuration)
        }
    }

    /** The `mp4a` box describing AAC with its AudioSpecificConfig, for any MP4 or QuickTime file. */
    fun aacSampleEntry(sampleRate: Int, channels: Int, config: ByteArray): ByteArray = soundEntry("mp4a", sampleRate, channels, esds(config))

    /** The `Opus` box describing a sound track, for any MP4 or QuickTime file. */
    fun opusSampleEntry(format: AudioFormat.Opus): ByteArray = soundEntry(
        "Opus", format.sampleRate, format.channels,
        box("dOps") {
            u8(0) // version
            u8(format.channels)
            u16(0) // pre-skip
            writeInt(format.sampleRate)
            u16(0) // output gain
            u8(0) // channel mapping family
        },
    )

    private fun soundEntry(type: String, sampleRate: Int, channels: Int, description: ByteArray) = box(type) {
        write(ByteArray(6))
        u16(1) // data reference index
        write(ByteArray(8))
        u16(channels)
        u16(16) // sample size
        u16(0)
        u16(0)
        writeInt(sampleRate shl 16)
        write(description)
    }

    /** @param parameterSets a keyframe's, as [VideoFrame.parameterSets] gives them. */
    fun initSegment(codec: VideoCodec, parameterSets: List<ByteArray>, audio: AudioFormat? = null): ByteArray {
        val (width, height) = pictureSize(codec, parameterSets[parameterSets.size - 2])
        val sampleEntry = videoSampleEntry(codec, parameterSets)
        val stbl = box("stbl") {
            write(fullBox("stsd", 0, 0) { writeInt(1); write(sampleEntry) })
            write(fullBox("stts", 0, 0) { writeInt(0) })
            write(fullBox("stsc", 0, 0) { writeInt(0) })
            write(fullBox("stsz", 0, 0) { writeInt(0); writeInt(0) })
            write(fullBox("stco", 0, 0) { writeInt(0) })
        }
        val minf = box("minf") {
            write(fullBox("vmhd", 0, 1) { write(ByteArray(8)) })
            write(box("dinf") { write(fullBox("dref", 0, 0) { writeInt(1); write(fullBox("url ", 0, 1) {}) }) })
            write(stbl)
        }
        val mdia = box("mdia") {
            write(fullBox("mdhd", 0, 0) { writeInt(0); writeInt(0); writeInt(TIMESCALE); writeInt(0); u16(0x55C4); u16(0) })
            write(fullBox("hdlr", 0, 0) { writeInt(0); writeString("vide"); write(ByteArray(12)); writeString("Vigil"); u8(0) })
            write(minf)
        }
        val tkhd = fullBox("tkhd", 0, 3) {
            writeInt(0); writeInt(0); writeInt(1); writeInt(0); writeInt(0) // times, track 1, duration
            write(ByteArray(8))
            u16(0); u16(0); u16(0); u16(0) // layer, group, volume
            writeMatrix()
            writeInt(width shl 16)
            writeInt(height shl 16)
        }
        val mvhd = fullBox("mvhd", 0, 0) {
            writeInt(0); writeInt(0); writeInt(TIMESCALE); writeInt(0)
            writeInt(0x10000) // rate
            u16(0x100) // volume
            write(ByteArray(10))
            writeMatrix()
            write(ByteArray(24))
            writeInt(if (audio == null) 2 else 3) // next track
        }
        val mvex = box("mvex") {
            write(trex(VIDEO))
            if (audio != null) write(trex(SOUND))
        }
        val ftyp = box("ftyp") { writeString("isom"); writeInt(0x200); writeString("isomiso5avc1") }
        val moov = box("moov") {
            write(mvhd)
            write(box("trak") { write(tkhd); write(mdia) })
            if (audio != null) write(soundTrak(audio))
            write(mvex)
        }
        return ftyp + moov
    }

    private fun trex(track: Int) = fullBox("trex", 0, 0) { writeInt(track); writeInt(1); writeInt(0); writeInt(0); writeInt(0) }

    private fun soundTrak(audio: AudioFormat): ByteArray {
        val entry = when (audio) {
            is AudioFormat.Aac -> aacSampleEntry(audio.sampleRate, audio.channels, audio.config)
            is AudioFormat.Opus -> opusSampleEntry(audio)
            is AudioFormat.Pcm16 -> soundEntry(
                "fLaC", audio.sampleRate, audio.channels,
                fullBox("dfLa", 0, 0) { write(Flac.streamInfo(audio.sampleRate, audio.channels)) },
            )
        }
        val stbl = box("stbl") {
            write(fullBox("stsd", 0, 0) { writeInt(1); write(entry) })
            write(fullBox("stts", 0, 0) { writeInt(0) })
            write(fullBox("stsc", 0, 0) { writeInt(0) })
            write(fullBox("stsz", 0, 0) { writeInt(0); writeInt(0) })
            write(fullBox("stco", 0, 0) { writeInt(0) })
        }
        val minf = box("minf") {
            write(fullBox("smhd", 0, 0) { u16(0); u16(0) })
            write(box("dinf") { write(fullBox("dref", 0, 0) { writeInt(1); write(fullBox("url ", 0, 1) {}) }) })
            write(stbl)
        }
        val mdia = box("mdia") {
            write(fullBox("mdhd", 0, 0) { writeInt(0); writeInt(0); writeInt(audio.sampleRate); writeInt(0); u16(0x55C4); u16(0) })
            write(fullBox("hdlr", 0, 0) { writeInt(0); writeString("soun"); write(ByteArray(12)); writeString("Vigil"); u8(0) })
            write(minf)
        }
        val tkhd = fullBox("tkhd", 0, 3) {
            writeInt(0); writeInt(0); writeInt(SOUND); writeInt(0); writeInt(0)
            write(ByteArray(8))
            u16(0); u16(0); u16(0x100); u16(0) // layer, group, volume
            writeMatrix()
            writeInt(0)
            writeInt(0)
        }
        return box("trak") { write(tkhd); write(mdia) }
    }

    /** The MPEG-4 descriptors that carry AAC's AudioSpecificConfig. */
    private fun esds(config: ByteArray) = fullBox("esds", 0, 0) {
        val decoderSpecific = byteArrayOf(0x05, config.size.toByte()) + config
        val decoderConfig = byteArrayOf(0x04, (13 + decoderSpecific.size).toByte(), 0x40, 0x15) + ByteArray(11) + decoderSpecific
        val slConfig = byteArrayOf(0x06, 0x01, 0x02)
        u8(0x03) // ES descriptor
        u8(3 + decoderConfig.size + slConfig.size)
        u16(SOUND)
        u8(0)
        write(decoderConfig)
        write(slConfig)
    }

    /** One sound frame, starting [decodeTime] samples in; [frame]'s format must be the init segment's. */
    fun audioFragment(sequence: Int, decodeTime: Long, frame: AudioFrame): ByteArray = when (val format = frame.format) {
        is AudioFormat.Compressed -> trackFragment(SOUND, sequence, decodeTime, format.samples(frame.data), frame.data, SYNC_SAMPLE)
        is AudioFormat.Pcm16 -> trackFragment(
            SOUND, sequence, decodeTime, format.samples(frame.data), Flac.frame(frame.data, format.sampleRate, format.channels, decodeTime), SYNC_SAMPLE,
        )
    }

    private const val SYNC_SAMPLE = 0x02000000

    /** One frame's picture data, lasting [duration] from [decodeTime]. */
    fun fragment(sequence: Int, decodeTime: Long, duration: Int, frame: VideoFrame): ByteArray =
        trackFragment(VIDEO, sequence, decodeTime, duration, frame.lengthPrefixed(), if (frame.isKeyframe) SYNC_SAMPLE else 0x01010000)

    private fun trackFragment(track: Int, sequence: Int, decodeTime: Long, duration: Int, data: ByteArray, flags: Int): ByteArray {
        fun moof(dataOffset: Int) = box("moof") {
            write(fullBox("mfhd", 0, 0) { writeInt(sequence) })
            write(
                box("traf") {
                    write(fullBox("tfhd", 0, 0x020000) { writeInt(track) }) // default-base-is-moof
                    write(fullBox("tfdt", 1, 0) { writeLong(decodeTime) })
                    write(fullBox("trun", 0, 0x000701) { writeInt(1); writeInt(dataOffset); writeInt(duration); writeInt(data.size); writeInt(flags) })
                },
            )
        }
        // The data offset runs from the start of moof to the samples, just past mdat's header.
        val moof = moof(moof(0).size + 8)
        return moof + box("mdat") { write(data) }
    }

    private fun Buffer.writeMatrix() = intArrayOf(0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000).forEach(::writeInt)

    private fun Buffer.u8(value: Int) = writeByte(value.toByte())

    private fun Buffer.u16(value: Int) = writeShort(value.toShort())

    private fun box(type: String, content: Buffer.() -> Unit): ByteArray {
        val body = Buffer().apply(content)
        return Buffer().apply {
            writeInt(8 + body.size.toInt())
            writeString(type)
            transferFrom(body)
        }.readByteArray()
    }

    private fun fullBox(type: String, version: Int, flags: Int, content: Buffer.() -> Unit): ByteArray =
        box(type) {
            writeInt((version shl 24) or flags)
            content()
        }
}
