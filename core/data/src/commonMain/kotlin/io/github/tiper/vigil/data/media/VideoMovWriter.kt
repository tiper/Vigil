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
import kotlinx.io.RawSource
import kotlinx.io.Sink
import kotlinx.io.buffered

/**
 * Writes a camera's H.264 or H.265 as it arrives into a QuickTime movie, with its sound: nothing
 * is decoded, so the recording is exactly what the camera sent, at the size it sent it. AAC goes
 * in as it came and PCM as 16-bit samples. The track's matrix carries [orientation].
 *
 * Starts at the first keyframe. Samples go to [mdat] as they arrive; [finish] then writes the
 * header, which needs every sample's size and place, followed by that data.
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
    private val sizes = ArrayList<Int>()
    private val offsets = ArrayList<Long>()
    private val times = ArrayList<Long>()
    private val keyframes = ArrayList<Int>()

    private var soundFormat: AudioFormat? = null
    private var soundDelayMs = 0L
    private val soundSizes = ArrayList<Int>()
    private val soundOffsets = ArrayList<Long>()
    private val soundSamples = ArrayList<Int>()

    val frameCount: Int get() = sizes.size

    private val isFull: Boolean get() = sizes.size >= maxFrames || soundSizes.size >= maxFrames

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
        if (frame.isKeyframe) keyframes += sizes.size + 1
        offsets += mdatSize
        sizes += data.size
        times += frame.timestamp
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
        if (times.isEmpty()) return true
        val format = soundFormat ?: chunk.format.also {
            soundFormat = it
            soundDelayMs = (times.last() - times.first()) * MOVIE_TIMESCALE / VIDEO_TIMESCALE
        }
        if (chunk.format != format) return true
        soundOffsets += mdatSize
        soundSizes += chunk.data.size
        soundSamples += format.samples(chunk.data)
        mdat.write(chunk.data)
        mdatSize += chunk.data.size
        return true
    }

    /** Flushes buffered samples; call before reading the scratch back for [finish]. */
    fun flush() = mdat.flush()

    /** Writes the complete file to [out], copying the samples from [mdatData]. */
    fun finish(out: RawSink, mdatData: RawSource) {
        mdat.close()
        writeMovie(out, mdatData, mdatSize, ::moov)
    }

    /** Each frame lasts until the next, the last as long as the one before it. Cameras' clocks can jump. */
    private fun durations(): List<Int> {
        val between = times.zipWithNext { a, b -> (b - a).takeIf { it in 1..MAX_FRAME_TICKS }?.toInt() ?: DEFAULT_FRAME_TICKS }
        return between + (between.lastOrNull() ?: DEFAULT_FRAME_TICKS)
    }

    private fun Buffer.chunkOffsets(offsets: List<Long>, dataOffset: Long) {
        if (mdatSize >= LARGE_MDAT) {
            write(fullBox("co64") { writeInt(offsets.size); offsets.forEach { writeLong(it + dataOffset) } })
        } else {
            write(fullBox("stco") { writeInt(offsets.size); offsets.forEach { writeInt((it + dataOffset).toInt()) } })
        }
    }

    private fun moov(dataOffset: Long): ByteArray {
        val sets = checkNotNull(parameterSets)
        val (width, height) = pictureSize(codec, sets[sets.size - 2])
        val durations = durations()
        val videoTicks = durations.sumOf { it.toLong() }
        val videoMs = videoTicks * MOVIE_TIMESCALE / VIDEO_TIMESCALE
        val format = soundFormat
        val soundMs = format?.let { soundSamples.sumOf { it.toLong() } * MOVIE_TIMESCALE / it.sampleRate } ?: 0L
        val movieMs = maxOf(videoMs, soundMs + soundDelayMs)

        val videoStbl = box("stbl") {
            write(fullBox("stsd") { writeInt(1); write(Fmp4.videoSampleEntry(codec, sets)) })
            val runs = durations.runs()
            write(fullBox("stts") { writeInt(runs.size); runs.forEach { (count, delta) -> writeInt(count); writeInt(delta) } })
            write(fullBox("stss") { writeInt(keyframes.size); keyframes.forEach(::writeInt) })
            write(fullBox("stsc") { writeInt(1); writeInt(1); writeInt(1); writeInt(1) })
            write(fullBox("stsz") { writeInt(0); writeInt(sizes.size); sizes.forEach(::writeInt) })
            chunkOffsets(offsets, dataOffset)
        }
        val video = box("trak") {
            write(tkhd(track = 1, movieMs.toInt(), volume = 0, orientationMatrix(orientation, width, height), width, height))
            write(
                box("mdia") {
                    write(mdhd(VIDEO_TIMESCALE, videoTicks))
                    write(handler("mhlr", "vide", "Vigil video"))
                    write(minf(vmhd(), videoStbl))
                },
            )
        }
        return box("moov") {
            write(mvhd(MOVIE_TIMESCALE, movieMs.toInt(), nextTrack = if (format == null) 2 else 3))
            write(video)
            if (format != null) write(soundTrak(format, soundMs, movieMs, dataOffset))
        }
    }

    private fun soundTrak(format: AudioFormat, soundMs: Long, movieMs: Long, dataOffset: Long): ByteArray {
        val entry = when (format) {
            is AudioFormat.Aac -> Fmp4.aacSampleEntry(format.sampleRate, format.channels, format.config)
            is AudioFormat.Opus -> Fmp4.opusSampleEntry(format)
            is AudioFormat.Pcm16 -> box("sowt") { // little-endian 16-bit samples
                write(ByteArray(6))
                writeShort(1) // data reference index
                write(ByteArray(8)) // version, revision, vendor
                writeShort(format.channels.toShort())
                writeShort(16)
                writeShort(0); writeShort(0) // compression, packet size
                writeInt(format.sampleRate shl 16)
            }
        }
        val pcm = format is AudioFormat.Pcm16
        val stbl = box("stbl") {
            write(fullBox("stsd") { writeInt(1); write(entry) })
            val count = soundSamples.sumOf { it.toLong() }
            if (pcm) {
                // Each sample a tick long; one chunk per piece received.
                write(fullBox("stts") { writeInt(1); writeInt(count.toInt()); writeInt(1) })
                val runs = soundSamples.runs()
                val entries = ArrayList<Pair<Int, Int>>()
                var chunk = 1
                for ((chunks, samples) in runs) {
                    entries += chunk to samples
                    chunk += chunks
                }
                write(fullBox("stsc") { writeInt(entries.size); entries.forEach { (first, samples) -> writeInt(first); writeInt(samples); writeInt(1) } })
                write(fullBox("stsz") { writeInt(2 * format.channels); writeInt(count.toInt()) })
            } else {
                val runs = soundSamples.runs()
                write(fullBox("stts") { writeInt(runs.size); runs.forEach { (packets, samples) -> writeInt(packets); writeInt(samples) } })
                write(fullBox("stsc") { writeInt(1); writeInt(1); writeInt(1); writeInt(1) })
                write(fullBox("stsz") { writeInt(0); writeInt(soundSizes.size); soundSizes.forEach(::writeInt) })
            }
            chunkOffsets(soundOffsets, dataOffset)
        }
        return box("trak") {
            write(tkhd(track = 2, movieMs.toInt(), volume = 0x100, IDENTITY, width = 0, height = 0))
            write(
                box("edts") {
                    write(
                        fullBox("elst") {
                            writeInt(if (soundDelayMs > 0) 2 else 1)
                            if (soundDelayMs > 0) {
                                writeInt(soundDelayMs.toInt()); writeInt(-1); writeInt(0x10000)
                            }
                            writeInt(soundMs.toInt()); writeInt(0); writeInt(0x10000)
                        },
                    )
                },
            )
            write(
                box("mdia") {
                    write(mdhd(format.sampleRate, soundSamples.sumOf { it.toLong() }))
                    write(handler("mhlr", "soun", "Vigil sound"))
                    write(minf(fullBox("smhd") { writeShort(0); writeShort(0) }, stbl))
                },
            )
        }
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
