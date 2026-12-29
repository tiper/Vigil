package io.github.tiper.vigil.data.media

import io.github.tiper.vigil.data.repository.DefaultMediaRepository
import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.Rotation
import io.github.tiper.vigil.video.AudioFormat
import io.github.tiper.vigil.video.VideoFrame
import kotlinx.datetime.TimeZone
import kotlinx.io.Buffer
import kotlinx.io.RawSink
import kotlinx.io.readByteArray
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

class MediaWritersTest {

    /** SOI, a SOF0 header for [width]x[height], then EOI, padded to [size] bytes. */
    private fun jpeg(width: Int, height: Int, size: Int = 32) = ByteArray(size).also {
        val header = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 0, 4, 0, 0,
            0xFF.toByte(), 0xC0.toByte(), 0, 17, 8,
            (height shr 8).toByte(), height.toByte(), (width shr 8).toByte(), width.toByte(),
        )
        header.copyInto(it)
        it[size - 2] = 0xFF.toByte()
        it[size - 1] = 0xD9.toByte()
    }

    @Test
    fun readsJpegDimensions() {
        assertEquals(1280 to 720, Jpeg.dimensions(jpeg(1280, 720)))
        assertEquals(null, Jpeg.dimensions(byteArrayOf(1, 2, 3)))
    }

    private fun ByteArray.u16(at: Int) = ((this[at].toInt() and 0xFF) shl 8) or (this[at + 1].toInt() and 0xFF)

    private fun ByteArray.int(at: Int) = (u16(at) shl 16) or u16(at + 2)

    /** Where the box of [type] starts, by its FourCC (fine for these small files). */
    private fun ByteArray.box(type: String, after: Int = 0) = (after + 4 until size - 4).first { decodeToString(it, it + 4) == type } - 4

    @Test
    fun writesAMovWithEachFramesDurationAndTheOrientationMatrix() {
        val scratch = Buffer()
        val writer = MjpegMovWriter(scratch, PictureOrientation(Rotation.Quarter))
        writer.addFrame(jpeg(640, 360, size = 33), 0.milliseconds)
        writer.addFrame(jpeg(640, 360), 100.milliseconds)
        writer.addFrame(jpeg(640, 360), 100.milliseconds) // same time: dropped
        writer.addFrame(jpeg(640, 360), 300.milliseconds)
        writer.flush()
        assertEquals(3, writer.frameCount)
        val out = Buffer()
        writer.finish(out)
        scratch.transferTo(out)
        val file = out.readByteArray()

        assertEquals("ftyp", file.decodeToString(4, 8))
        val mdat = file.box("mdat")
        assertEquals(file.size - mdat, file.int(mdat))
        assertEquals(mdat + 8, file.int(file.box("stco") + 16)) // the one chunk starts after mdat's header
        val stsz = file.box("stsz")
        assertEquals(listOf(33, 32, 32), (0 until 3).map { file.int(stsz + 20 + it * 4) })
        // Durations 100, 200, and the last as long as the one before: (1 × 100), (2 × 200).
        val stts = file.box("stts")
        assertEquals(listOf(2, 1, 100, 2, 200), (0 until 5).map { file.int(stts + 12 + it * 4) })
        // Quarter turn clockwise: b = 1, c = -1, tx = the picture's height.
        val matrix = file.box("tkhd") + 8 + 4 + 36
        assertEquals(listOf(0, 0x10000, 0, -0x10000, 0, 0, 360 shl 16, 0), (0 until 8).map { file.int(matrix + it * 4) })
        assertEquals(640, file.int(matrix + 36) shr 16)
        assertEquals(360, file.int(matrix + 40) shr 16)
    }

    @Test
    fun saysWhenTheMovieHoldsNoMoreFrames() {
        val writer = MjpegMovWriter(Buffer(), PictureOrientation(), maxFrames = 3)
        val added = List(4) { writer.addFrame(jpeg(2, 2), it.milliseconds) }
        assertEquals(listOf<Any>(true, true, true, false), added)
        assertEquals(3, writer.frameCount)
    }

    @Test
    fun tagsSnapshotsWithTheirOrientation() {
        val cameraExif = byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, 8) + "Exif".encodeToByteArray() + byteArrayOf(0, 0)
        val original = jpeg(640, 360).let { it.copyOfRange(0, 2) + cameraExif + it.copyOfRange(2, it.size) }
        val tagged = Jpeg.withOrientation(original, PictureOrientation(Rotation.Quarter))

        assertEquals(0xFFD8, tagged.u16(0))
        assertEquals(0xFFE1, tagged.u16(2))
        assertEquals(0x0112, tagged.u16(22))
        assertEquals(6, tagged.u16(30)) // rotate 90° clockwise to view
        assertEquals(1, tagged.toList().windowed(4).count { it == "Exif".encodeToByteArray().toList() })
        assertEquals(1280 to 720, Jpeg.dimensions(jpeg(1280, 720)))
        assertEquals(640 to 360, Jpeg.dimensions(tagged))
        assertEquals(original.size - cameraExif.size + 36, tagged.size)
        // Mirrored versions of each turn.
        val tags = Rotation.entries.map { Jpeg.withOrientation(original, PictureOrientation(it, mirrored = true)).u16(30) }
        assertEquals(listOf(2, 5, 4, 7), tags)
    }

    @OptIn(ExperimentalTime::class)
    @Test
    fun fileNamesAreSafeEverywhere() {
        val now = Instant.parse("2026-11-02T08:05:09Z")
        fun name(camera: String, extension: String) = DefaultMediaRepository.fileName(camera, extension, now, TimeZone.UTC, "3fa9c1")
        assertEquals("Front door 2026-11-02 08.05.09 3fa9c1.jpg", name("Front door", "jpg"))
        assertEquals("a_b_c 2026-11-02 08.05.09 3fa9c1.mov", name("a/b:c", "mov"))
        assertEquals("Camera 2026-11-02 08.05.09 3fa9c1.jpg", name("  ", "jpg"))
        assertEquals(
            "Front 2026-11-02 08.05.09 3fa9c1.jpg",
            DefaultMediaRepository.fileName("Front", "jpg", Instant.parse("2026-11-02T08:05:09Z"), TimeZone.of("Europe/Lisbon"), "3fa9c1"),
        )
    }

    private val sps = byteArrayOf(0x67, 0x42, 0xC0.toByte(), 0x1E, 0xDA.toByte(), 0x02, 0x80.toByte(), 0xBF.toByte(), 0xE5.toByte(), 0xC0.toByte(), 0x44, 0, 0, 3, 0, 4, 0, 0, 3, 0, 0xF2.toByte(), 0x3C, 0x58, 0xBA.toByte(), 0x80.toByte())
    private val pps = byteArrayOf(0x68, 0xCE.toByte(), 0x3C, 0x80.toByte())

    private fun videoFrame(timestamp: Long, isKeyframe: Boolean, sps: ByteArray = this.sps) = VideoFrame(
        if (isKeyframe) listOf(sps, pps, byteArrayOf(0x65, 1, 2, 3)) else listOf(byteArrayOf(0x41, 1, 2)),
        timestamp,
        isKeyframe,
    )

    @Test
    fun aMovieHeaderCanBeWrittenAgain() {
        val jpegs = MjpegMovWriter(Buffer(), PictureOrientation())
        jpegs.addFrame(jpeg(640, 360), 0.milliseconds)
        jpegs.addFrame(jpeg(640, 360), 100.milliseconds)
        val video = VideoMovWriter(Buffer(), PictureOrientation())
        video.addVideo(videoFrame(0, isKeyframe = true))
        video.addSound(AudioChunk(AudioFormat.Opus(2), byteArrayOf(0x78, 1)))
        video.addVideo(videoFrame(3_600, isKeyframe = false))
        for (finish in listOf(jpegs::finish, video::finish)) {
            val first = Buffer().also(finish).readByteArray()
            assertContentEquals(first, Buffer().also(finish).readByteArray())
        }
    }

    @Test
    fun aVideoMovieKeepsOpusPacketsAsLongAsTheyAre() {
        val scratch = Buffer()
        val writer = VideoMovWriter(scratch, PictureOrientation())
        writer.addVideo(videoFrame(0, isKeyframe = true))
        writer.addSound(AudioChunk(AudioFormat.Opus(2), byteArrayOf(0x78, 1))) // 20 ms
        writer.addSound(AudioChunk(AudioFormat.Opus(2), byteArrayOf(0x70, 1))) // 10 ms
        writer.addVideo(videoFrame(3_600, isKeyframe = false))
        writer.flush()
        val out = Buffer()
        writer.finish(out)
        scratch.transferTo(out)
        val file = out.readByteArray()

        val opus = file.box("Opus")
        assertEquals(48_000, file.int(file.box("dOps", after = opus) + 12))
        val stts = file.box("stts", after = opus)
        assertEquals(2, file.int(stts + 12))
        assertEquals(960, file.int(stts + 20))
        assertEquals(480, file.int(stts + 28))
    }

    @Test
    fun aVideoMovieStartsAtTheFirstKeyframeAndStopsWhenTheStreamChanges() {
        val scratch = Buffer()
        val writer = VideoMovWriter(scratch, PictureOrientation())
        assertEquals(true, writer.addVideo(videoFrame(0, isKeyframe = false))) // nothing to decode it from
        writer.addSound(AudioChunk(AudioFormat.Pcm16(8000, 1), ByteArray(160)))
        assertEquals(0, writer.frameCount)
        writer.addVideo(videoFrame(1_000, isKeyframe = true))
        writer.addVideo(videoFrame(4_600, isKeyframe = false))
        writer.addVideo(videoFrame(1_000_000_000, isKeyframe = false)) // the camera's clock jumped
        writer.addVideo(videoFrame(1_000_003_600, isKeyframe = true))
        writer.addSound(AudioChunk(AudioFormat.Pcm16(8000, 1), ByteArray(160)))
        assertEquals(false, writer.addVideo(videoFrame(1_000_007_200, isKeyframe = true, sps = sps + 0)))
        assertEquals(4, writer.frameCount)
        writer.flush()
        val out = Buffer()
        writer.finish(out)
        scratch.transferTo(out)
        val file = out.readByteArray()

        val stts = file.box("stts")
        assertEquals(1, file.int(stts + 12)) // every frame 3,600 ticks: the jump doesn't count
        assertEquals(4, file.int(stts + 16))
        assertEquals(3_600, file.int(stts + 20))
        val stss = file.box("stss")
        assertEquals(2, file.int(stss + 12))
        assertEquals(1, file.int(stss + 16))
        assertEquals(4, file.int(stss + 20))
        val mdat = file.box("mdat")
        assertEquals(mdat + 8, file.int(file.box("stco") + 16))
        assertEquals(0x65, file[mdat + 12].toInt()) // the keyframe's picture, after its length
        assertEquals("sowt", file.decodeToString(file.box("sowt") + 4, file.box("sowt") + 8))
        assertEquals(8_000, file.int(file.box("mdhd", after = stss) + 20))
        assertEquals(80, file.int(file.box("stsz", after = file.box("sowt")) + 16)) // 160 bytes of 16-bit samples
    }

    @Test
    fun aVideoMovieThatHoldsNoMoreFramesIsStillWhole() {
        val scratch = Buffer()
        val writer = VideoMovWriter(scratch, PictureOrientation(), maxFrames = 3)
        // The camera's clock stands still, so only counting the frames ends it.
        val added = List(4) { writer.addVideo(videoFrame(0, isKeyframe = it == 0)) }
        assertEquals(listOf(true, true, true, false), added)
        writer.flush()
        val out = Buffer()
        writer.finish(out)
        scratch.transferTo(out)
        val file = out.readByteArray()

        val stsz = file.box("stsz")
        assertEquals(listOf(3, 8, 7, 7), (0 until 4).map { file.int(stsz + 16 + it * 4) })
        val stss = file.box("stss")
        assertEquals(listOf(1, 1), (0 until 2).map { file.int(stss + 12 + it * 4) }) // one keyframe, the first
        val mdat = file.box("mdat")
        assertEquals(8 + 8 + 7 + 7, file.int(mdat))
        assertEquals(file.size - mdat, file.int(mdat))
    }

    @Test
    fun aVideoMovieSaysHowMuchSoundEachPieceHolds() {
        val scratch = Buffer()
        val writer = VideoMovWriter(scratch, PictureOrientation())
        writer.addVideo(videoFrame(0, isKeyframe = true))
        listOf(160, 160, 320, 160).forEach { writer.addSound(AudioChunk(AudioFormat.Pcm16(8000, 1), ByteArray(it))) }
        writer.flush()
        val out = Buffer()
        writer.finish(out)
        scratch.transferTo(out)
        val file = out.readByteArray()

        // The first two hold 80 samples each, the third 160 and the fourth 80.
        val stsc = file.box("stsc", after = file.box("sowt"))
        assertEquals(listOf(3, 1, 80, 1, 3, 160, 1, 4, 80, 1), List(10) { file.int(stsc + 12 + it * 4) })
    }

    @Test
    fun aVideoMovieEndsWhenItHoldsNoMoreSound() {
        val scratch = Buffer()
        val writer = VideoMovWriter(scratch, PictureOrientation(), maxFrames = 3)
        writer.addVideo(videoFrame(0, isKeyframe = true))
        val added = List(4) { writer.addSound(AudioChunk(AudioFormat.Opus(2), byteArrayOf(0x78, 1))) }
        assertEquals(listOf(true, true, true, false), added)
        assertEquals(false, writer.addVideo(videoFrame(3_600, isKeyframe = false)))
        writer.flush()
        val out = Buffer()
        writer.finish(out)
        scratch.transferTo(out)
        val file = out.readByteArray()
        assertEquals(3, file.int(file.box("stsz", after = file.box("Opus")) + 16))
    }

    /** Where a movie goes; remembers the most it was given in one go. */
    private class LargestWrite : RawSink {
        var bytes = 0L

        override fun write(source: Buffer, byteCount: Long) {
            bytes = maxOf(bytes, byteCount)
            source.skip(byteCount)
        }

        override fun flush() = Unit

        override fun close() = Unit
    }

    /** A long recording's header takes megabytes, more than a small phone may have left. */
    @Test
    fun writesALongMoviesHeaderInPieces() {
        val frames = 20_000 // at least 12 bytes each in the header
        val limit = frames * 5L // the sizes, 4 bytes each, are in memory already and may go out together
        val scratch = Buffer()
        val video = VideoMovWriter(scratch, PictureOrientation())
        repeat(frames) {
            video.addVideo(videoFrame(it * 3_600L + it % 2, isKeyframe = it == 0))
            video.addSound(AudioChunk(AudioFormat.Opus(2), byteArrayOf(0x78, 1)))
        }
        video.flush()
        val videoOut = LargestWrite()
        video.finish(videoOut)

        val jpegScratch = Buffer()
        val jpegs = MjpegMovWriter(jpegScratch, PictureOrientation())
        repeat(frames) { jpegs.addFrame(jpeg(2, 2), (it * 40 + it % 2).milliseconds) }
        jpegs.flush()
        val jpegsOut = LargestWrite()
        jpegs.finish(jpegsOut)

        assertTrue(videoOut.bytes < limit, "${videoOut.bytes} bytes at once")
        assertTrue(jpegsOut.bytes < limit, "${jpegsOut.bytes} bytes at once")
    }
}
