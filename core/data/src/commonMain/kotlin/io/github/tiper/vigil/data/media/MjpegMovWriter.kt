package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.domain.model.PictureOrientation
import kotlinx.io.RawSink
import kotlinx.io.RawSource
import kotlinx.io.Sink
import kotlinx.io.buffered
import kotlin.time.Duration

/**
 * Writes Motion-JPEG frames as a QuickTime movie, which QuickTime, iOS, VLC and ffmpeg play
 * without transcoding. Each frame lasts until the next one arrives, so a camera's uneven frame
 * rate plays back in real time. The track's matrix carries [orientation]: players turn the
 * picture as they show it, without re-encoding.
 *
 * Frame data goes to [mdat] as it arrives. [finish] then writes the header, which needs every
 * frame's size and time, followed by that data.
 */
internal class MjpegMovWriter(
    mdat: RawSink,
    private val orientation: PictureOrientation,
    private val maxFrames: Int = MAX_FRAMES,
) {
    private val mdat: Sink = mdat.buffered()
    private val sizes = ArrayList<Int>()
    private val times = ArrayList<Long>()
    private var mdatSize = 0L
    private var width = 0
    private var height = 0

    val frameCount: Int get() = sizes.size

    /**
     * @param timestamp time since the recording started; frames out of order are dropped.
     * @return `false` once the movie can hold no more.
     */
    fun addFrame(jpeg: ByteArray, timestamp: Duration): Boolean {
        val time = timestamp.inWholeMilliseconds
        if (mdatSize + jpeg.size > MAX_MDAT_BYTES || frameCount >= maxFrames) return false
        if (times.lastOrNull()?.let { time <= it } == true) return true
        if (width == 0) Jpeg.dimensions(jpeg)?.let { (w, h) -> width = w; height = h }
        mdat.write(jpeg)
        mdatSize += jpeg.size
        sizes += jpeg.size
        times += time
        return true
    }

    /** Flushes buffered frame data; call before reading the scratch back for [finish]. */
    fun flush() = mdat.flush()

    /** Writes the complete file to [out], copying the frame data from [mdatData]. */
    fun finish(out: RawSink, mdatData: RawSource) {
        mdat.close()
        writeMovie(out, mdatData, mdatSize, ::moov)
    }

    /** Each frame lasts until the next; the last one as long as the one before it. */
    private fun durations(): List<Int> =
        times.zipWithNext { a, b -> (b - a).toInt() }.let { it + (it.lastOrNull() ?: DEFAULT_FRAME_MS) }

    private fun moov(dataOffset: Long): ByteArray {
        val durations = durations()
        val duration = durations.sum()
        val sampleEntry = box("jpeg") {
            write(ByteArray(6))
            writeShort(1) // data reference index
            writeShort(0) // version
            writeShort(0) // revision
            writeInt(0) // vendor
            writeInt(0) // temporal quality
            writeInt(0x200) // spatial quality: normal
            writeShort(width.toShort())
            writeShort(height.toShort())
            writeInt(0x480000) // 72 dpi
            writeInt(0x480000)
            writeInt(0) // data size
            writeShort(1) // frames per sample
            write(pascalString("Photo - JPEG", 32))
            writeShort(24) // depth
            writeShort(-1) // no colour table
        }
        val stbl = box("stbl") {
            write(fullBox("stsd") { writeInt(1); write(sampleEntry) })
            val runs = durations.runs()
            write(fullBox("stts") { writeInt(runs.size); runs.forEach { (count, delta) -> writeInt(count); writeInt(delta) } })
            // All samples in one chunk.
            write(fullBox("stsc") { writeInt(1); writeInt(1); writeInt(sizes.size); writeInt(1) })
            write(fullBox("stsz") { writeInt(0); writeInt(sizes.size); sizes.forEach(::writeInt) })
            write(fullBox("stco") { writeInt(1); writeInt(dataOffset.toInt()) })
        }
        val mdia = box("mdia") {
            write(mdhd(TIMESCALE, duration.toLong()))
            write(handler("mhlr", "vide", "Vigil video"))
            write(minf(vmhd(), stbl))
        }
        val tkhd = tkhd(track = 1, duration, volume = 0, orientationMatrix(orientation, width, height), width, height)
        return box("moov") {
            write(mvhd(TIMESCALE, duration, nextTrack = 2))
            write(box("trak") { write(tkhd); write(mdia) })
        }
    }

    companion object {
        private const val TIMESCALE = 1000
        private const val DEFAULT_FRAME_MS = 40

        /** Sizes and offsets are 32-bit; stop well before 4 GiB. */
        const val MAX_MDAT_BYTES = 3_900_000_000L

        /** Over nine hours at 30 frames a second: every frame's size and time is kept until [finish]. */
        const val MAX_FRAMES = 1_000_000
    }
}
