package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.rtsp.Fmp4
import io.github.tiper.vigil.video.AudioFormat
import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.VideoFrame
import io.github.tiper.vigil.video.pictureSize
import kotlinx.io.Buffer
import kotlinx.io.RawSink
import kotlinx.io.Sink
import kotlinx.io.buffered

/**
 * Writes a camera's H.264 or H.265 as it arrives into a QuickTime movie, with its sound: nothing
 * is decoded, so the recording is exactly what the camera sent, at the size it sent it. AAC goes
 * in as it came and PCM as 16-bit samples. The track's matrix carries [orientation].
 *
 * Starts at the first keyframe. Samples go to [mdat] as they arrive; [finish] then writes the
 * header, which needs every sample's size and place, and which that data follows.
 */
internal class VideoMovWriter(
    mdat: RawSink,
    private val orientation: PictureOrientation,
    private val maxFrames: Int = MAX_FRAMES,
) {
    private val mdat: Sink = mdat.buffered()
    private var mdatSize = 0L

    private var codec = VideoCodec.H264
    private var parameterSets: List<ByteArray>? = null

    // Ints, and Longs for the offsets: a list would box them, several times the memory over a long recording.
    private val sizes = Buffer()
    private val offsets = Buffer()
    private val durations = Buffer()
    private val keyframes = Buffer()

    private var firstTime = 0L
    private var lastTime = 0L
    private var lastDuration = DEFAULT_FRAME_TICKS
    private var videoTicks = 0L

    private var soundFormat: AudioFormat? = null
    private var soundDelayMs = 0L
    private val soundSizes = Buffer()
    private val soundOffsets = Buffer()
    private val soundSamples = Buffer()
    private var soundTicks = 0L

    val frameCount: Int get() = sizes.intCount

    private val isFull: Boolean get() = frameCount >= maxFrames || soundSizes.intCount >= maxFrames

    /**
     * @return `false` once the movie can hold no more, or the camera has changed resolution or
     * codec, which a movie can't follow.
     */
    fun addVideo(frame: VideoFrame): Boolean {
        if (isFull) return false
        val sets = parameterSets
        if (sets == null) {
            parameterSets = (if (frame.isKeyframe) frame.parameterSets else null) ?: return true
            codec = frame.codec
        } else if (frame.isKeyframe && !frame.parameterSets.sameAs(sets)) {
            return false
        }
        val data = frame.lengthPrefixed()
        if (data.isEmpty()) return true
        if (frameCount == 0) {
            firstTime = frame.timestamp
        } else {
            // Cameras' clocks can jump.
            lastDuration = (frame.timestamp - lastTime).takeIf { it in 1..MAX_FRAME_TICKS }?.toInt() ?: DEFAULT_FRAME_TICKS
            endFrame()
        }
        lastTime = frame.timestamp
        if (frame.isKeyframe) keyframes.writeInt(frameCount + 1)
        offsets.writeLong(mdatSize)
        sizes.writeInt(data.size)
        mdat.write(data)
        mdatSize += data.size
        return true
    }

    /**
     * Sound before the first frame has no picture to go with. A recording starts with the seconds
     * since the last keyframe, so the sound starts as far into the movie as the picture has got.
     *
     * @return `false` once the movie can hold no more.
     */
    fun addSound(chunk: AudioChunk): Boolean {
        if (isFull) return false
        if (frameCount == 0) return true
        val format = soundFormat ?: chunk.format.also {
            soundFormat = it
            soundDelayMs = (lastTime - firstTime) * MOVIE_TIMESCALE / VIDEO_TIMESCALE
        }
        if (chunk.format != format) return true
        val samples = format.samples(chunk.data)
        soundOffsets.writeLong(mdatSize)
        soundSizes.writeInt(chunk.data.size)
        soundSamples.writeInt(samples)
        soundTicks += samples
        mdat.write(chunk.data)
        mdatSize += chunk.data.size
        return true
    }

    /** Flushes buffered samples, to know whether they all fitted before anything is saved. */
    fun flush() = mdat.flush()

    private var ended = false

    /** Writes the movie's header to [out], for the samples to follow: as often as it takes to get one saved. */
    fun finish(out: RawSink) {
        if (!ended) {
            mdat.close()
            endFrame()
            ended = true
        }
        writeHeader(out, mdatSize, ::moov)
    }

    /** Each frame lasts until the next, the last as long as the one before it. */
    private fun endFrame() {
        durations.writeInt(lastDuration)
        videoTicks += lastDuration
    }

    private fun chunkOffsets(offsets: Buffer, dataOffset: Long): Box {
        val count = (offsets.size / Long.SIZE_BYTES).toInt()
        return if (mdatSize >= LARGE_MDAT) {
            table("co64", count, entrySize = 8) {
                val rest = offsets.copy()
                repeat(count) { writeLong(rest.readLong() + dataOffset) }
            }
        } else {
            table("stco", count, entrySize = 4) {
                val rest = offsets.copy()
                repeat(count) { writeInt((rest.readLong() + dataOffset).toInt()) }
            }
        }
    }

    private fun moov(dataOffset: Long): Box {
        val sets = checkNotNull(parameterSets)
        val (width, height) = pictureSize(codec, sets[sets.size - 2])
        val videoMs = videoTicks * MOVIE_TIMESCALE / VIDEO_TIMESCALE
        val format = soundFormat
        val soundMs = format?.let { soundTicks * MOVIE_TIMESCALE / it.sampleRate } ?: 0L
        val movieMs = maxOf(videoMs, soundMs + soundDelayMs)

        val stbl = box(
            "stbl",
            fullBox("stsd") { writeInt(1); write(Fmp4.videoSampleEntry(codec, sets)) },
            stts(durations),
            table("stss", keyframes.intCount, entrySize = 4) { write(keyframes.copy(), keyframes.size) },
            fullBox("stsc") { writeInt(1); writeInt(1); writeInt(1); writeInt(1) },
            stsz(sizes),
            chunkOffsets(offsets, dataOffset),
        )
        val video = box(
            "trak",
            tkhd(track = 1, movieMs.toInt(), volume = 0, orientationMatrix(orientation, width, height), width, height),
            box("mdia", mdhd(VIDEO_TIMESCALE, videoTicks), handler("mhlr", "vide", "Vigil video"), minf(vmhd(), stbl)),
        )
        val header = mvhd(MOVIE_TIMESCALE, movieMs.toInt(), nextTrack = if (format == null) 2 else 3)
        return if (format == null) box("moov", header, video) else box("moov", header, video, soundTrak(format, soundMs, movieMs, dataOffset))
    }

    private fun soundTrak(format: AudioFormat, soundMs: Long, movieMs: Long, dataOffset: Long): Box {
        val stsd = fullBox("stsd") {
            writeInt(1)
            when (format) {
                is AudioFormat.Aac -> write(Fmp4.aacSampleEntry(format.sampleRate, format.channels, format.config))
                is AudioFormat.Opus -> write(Fmp4.opusSampleEntry(format))
                is AudioFormat.Pcm16 -> write(sowt(format))
            }
        }
        val offsets = chunkOffsets(soundOffsets, dataOffset)
        val stbl = if (format is AudioFormat.Pcm16) {
            // Each sample a tick long; one chunk per piece received.
            box(
                "stbl",
                stsd,
                fullBox("stts") { writeInt(1); writeInt(soundTicks.toInt()); writeInt(1) },
                runTable("stsc", soundSamples, entrySize = 12) { first, _, samples ->
                    writeInt(first); writeInt(samples); writeInt(1)
                },
                fullBox("stsz") { writeInt(2 * format.channels); writeInt(soundTicks.toInt()) },
                offsets,
            )
        } else {
            box(
                "stbl",
                stsd,
                stts(soundSamples),
                fullBox("stsc") { writeInt(1); writeInt(1); writeInt(1); writeInt(1) },
                stsz(soundSizes),
                offsets,
            )
        }
        val elst = fullBox("elst") {
            writeInt(if (soundDelayMs > 0) 2 else 1)
            if (soundDelayMs > 0) {
                writeInt(soundDelayMs.toInt()); writeInt(-1); writeInt(0x10000)
            }
            writeInt(soundMs.toInt()); writeInt(0); writeInt(0x10000)
        }
        val smhd = fullBox("smhd") { writeShort(0); writeShort(0) }
        return box(
            "trak",
            tkhd(track = 2, movieMs.toInt(), volume = 0x100, IDENTITY, width = 0, height = 0),
            box("edts", elst),
            box("mdia", mdhd(format.sampleRate, soundTicks), handler("mhlr", "soun", "Vigil sound"), minf(smhd, stbl)),
        )
    }

    /** Little-endian 16-bit samples. */
    private fun sowt(format: AudioFormat.Pcm16) = box("sowt") {
        write(ByteArray(6))
        writeShort(1) // data reference index
        write(ByteArray(8)) // version, revision, vendor
        writeShort(format.channels.toShort())
        writeShort(16)
        writeShort(0); writeShort(0) // compression, packet size
        writeInt(format.sampleRate shl 16)
    }

    private fun List<ByteArray>?.sameAs(other: List<ByteArray>): Boolean =
        this != null && size == other.size && indices.all { this[it].contentEquals(other[it]) }

    private companion object {
        const val MOVIE_TIMESCALE = 1000
        const val VIDEO_TIMESCALE = Fmp4.TIMESCALE

        /** A frame's length when its timestamp is no use: 25 fps. */
        const val DEFAULT_FRAME_TICKS = 3_600

        /** Longer than any gap between frames that isn't the clock jumping or the camera stalling: 5 s. */
        const val MAX_FRAME_TICKS = 450_000L

        /**
         * Over nine hours at 30 frames a second, or five and a half of sound in 20 ms pieces: the
         * size, place and length of each is kept until [finish].
         */
        const val MAX_FRAMES = 1_000_000
    }
}
