package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.domain.model.PictureOrientation
import kotlinx.io.Buffer
import kotlinx.io.RawSink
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
 * frame's size and time, and which that data follows.
 */
internal class MjpegMovWriter(
    mdat: RawSink,
    private val orientation: PictureOrientation,
    private val maxFrames: Int = MAX_FRAMES,
) {
    private val mdat: Sink = mdat.buffered()
    private var mdatSize = 0L

    // Each frame's, as Ints: a list would box them, several times the memory over a long recording.
    private val sizes = Buffer()
    private val durations = Buffer()

    private var lastTime = 0L
    private var lastDuration = DEFAULT_FRAME_MS
    private var duration = 0
    private var width = 0
    private var height = 0

    val frameCount: Int get() = sizes.intCount

    /**
     * @param timestamp time since the recording started; frames out of order are dropped.
     * @return `false` once the movie can hold no more.
     */
    fun addFrame(jpeg: ByteArray, timestamp: Duration): Boolean {
        val time = timestamp.inWholeMilliseconds
        if (mdatSize + jpeg.size > MAX_MDAT_BYTES || frameCount >= maxFrames) return false
        if (frameCount > 0) {
            if (time <= lastTime) return true
            lastDuration = (time - lastTime).toInt()
            endFrame()
        }
        lastTime = time
        if (width == 0) Jpeg.dimensions(jpeg)?.let { (w, h) -> width = w; height = h }
        mdat.write(jpeg)
        mdatSize += jpeg.size
        sizes.writeInt(jpeg.size)
        return true
    }

    /** Flushes buffered frame data, to know whether it all fitted before anything is saved. */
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

    /** Each frame lasts until the next; the last one as long as the one before it. */
    private fun endFrame() {
        durations.writeInt(lastDuration)
        duration += lastDuration
    }

    private fun moov(dataOffset: Long): Box {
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
        val stbl = box(
            "stbl",
            fullBox("stsd") { writeInt(1); write(sampleEntry) },
            stts(durations),
            // All samples in one chunk.
            fullBox("stsc") { writeInt(1); writeInt(1); writeInt(frameCount); writeInt(1) },
            stsz(sizes),
            fullBox("stco") { writeInt(1); writeInt(dataOffset.toInt()) },
        )
        val mdia = box("mdia", mdhd(TIMESCALE, duration.toLong()), handler("mhlr", "vide", "Vigil video"), minf(vmhd(), stbl))
        val tkhd = tkhd(track = 1, duration, volume = 0, orientationMatrix(orientation, width, height), width, height)
        return box("moov", mvhd(TIMESCALE, duration, nextTrack = 2), box("trak", tkhd, mdia))
    }

    companion object {
        private const val TIMESCALE = 1000
        private const val DEFAULT_FRAME_MS = 40

        /** Sizes and offsets are 32-bit; stop well before 4 GiB. */
        const val MAX_MDAT_BYTES = 3_900_000_000L

        /** Over nine hours at 30 frames a second: every frame's size and length is kept until [finish]. */
        const val MAX_FRAMES = 1_000_000
    }
}
