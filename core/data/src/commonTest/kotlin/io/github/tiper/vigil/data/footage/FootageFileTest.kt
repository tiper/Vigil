package io.github.tiper.vigil.data.footage

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.FootageItem
import io.github.tiper.vigil.video.AudioFormat
import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.VideoFrame
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.io.Buffer
import kotlinx.io.readByteArray

class FootageFileTest {
    private fun video(at: Int, keyframe: Boolean, codec: VideoCodec = VideoCodec.H264) =
        FootageItem.Video(at.milliseconds, VideoFrame(listOf(byteArrayOf(1, 2, 3), ByteArray(0), byteArrayOf(4)), at * 90L, keyframe, codec))

    private fun file(vararg items: FootageItem) = Buffer().also { file ->
        FootageFile.writeHeader(file)
        items.forEach { FootageFile.write(file, it) }
    }

    @Test
    fun videoComesBackAsItWent() {
        val file = file(video(0, keyframe = true), video(40, keyframe = false, codec = VideoCodec.H265))
        assertTrue(FootageFile.readHeader(file))

        val first = assertIs<FootageItem.Video>(FootageFile.read(file))
        assertEquals(0.milliseconds, first.at)
        assertTrue(first.frame.isKeyframe)
        assertEquals(VideoCodec.H264, first.frame.codec)
        assertEquals(listOf(listOf<Byte>(1, 2, 3), emptyList(), listOf<Byte>(4)), first.frame.nals.map { it.toList() })

        val second = assertIs<FootageItem.Video>(FootageFile.read(file))
        assertEquals(40.milliseconds, second.at)
        assertEquals(3_600L, second.frame.timestamp)
        assertFalse(second.frame.isKeyframe)
        assertEquals(VideoCodec.H265, second.frame.codec)
        assertNull(FootageFile.read(file))
    }

    @Test
    fun picturesAndSoundComeBackAsTheyWent() {
        val aac = AudioFormat.Aac(16_000, 1, byteArrayOf(0x14, 0x08))
        val file = file(
            FootageItem.Picture(5.milliseconds, byteArrayOf(9, 8, 7)),
            FootageItem.Sound(6.milliseconds, AudioChunk(aac, byteArrayOf(1, 1))),
            FootageItem.Sound(7.milliseconds, AudioChunk(AudioFormat.Pcm16(8_000, 2), byteArrayOf(2, 2, 2, 2))),
            FootageItem.Sound(8.milliseconds, AudioChunk(AudioFormat.Opus(2), byteArrayOf(3))),
        )
        FootageFile.readHeader(file)

        assertContentEquals(byteArrayOf(9, 8, 7), assertIs<FootageItem.Picture>(FootageFile.read(file)).jpeg)
        val sounds = List(3) { assertIs<FootageItem.Sound>(FootageFile.read(file)) }
        assertEquals(listOf(aac, AudioFormat.Pcm16(8_000, 2), AudioFormat.Opus(2)), sounds.map { it.chunk.format })
        assertEquals(listOf(2, 4, 1), sounds.map { it.chunk.data.size })
        assertEquals(8.milliseconds, sounds.last().at)
    }

    @Test
    fun soundWithAnAbsurdConfigurationIsLeftOut() {
        val huge = AudioFormat.Aac(16_000, 1, ByteArray(FootageFile.MAX_AAC_CONFIG_BYTES + 1))
        val sound = FootageItem.Sound(1.milliseconds, AudioChunk(huge, byteArrayOf(1)))
        assertFalse(FootageFile.write(Buffer(), sound))
        val file = file(sound, video(2, keyframe = true))
        FootageFile.readHeader(file)
        assertIs<FootageItem.Video>(FootageFile.read(file))
        assertNull(FootageFile.read(file))
    }

    @Test
    fun aFileCutShortPlaysToItsLastWholePiece() {
        val whole = file(video(0, keyframe = true), video(40, keyframe = false)).readByteArray()
        val cut = Buffer().apply { write(whole, 0, whole.size - 3) }
        FootageFile.readHeader(cut)
        assertEquals(0.milliseconds, FootageFile.read(cut)?.at)
        assertNull(FootageFile.read(cut))
    }

    @Test
    fun somethingElseIsNotFootage() {
        assertFalse(FootageFile.readHeader(Buffer().apply { write(ByteArray(16)) }))
        assertFalse(FootageFile.readHeader(Buffer()))
    }

    @Test
    fun scanningFindsWherePlayingCanStartAndHowLongItLasts() {
        val items = arrayOf(
            video(0, keyframe = true),
            FootageItem.Sound(10.milliseconds, AudioChunk(AudioFormat.Pcm16(8_000, 1), ByteArray(4))),
            video(40, keyframe = false),
            video(2_000, keyframe = true),
            video(2_040, keyframe = false),
        )
        val file = file(*items)
        val bytes = file.copy().readByteArray()
        FootageFile.readHeader(file)
        val contents = FootageFile.scan(file)

        assertEquals(listOf(0.milliseconds, 2_000.milliseconds), contents.starts.map { it.at })
        assertEquals(2_040.milliseconds, contents.duration)
        assertEquals(5, contents.pieces)

        // Reading from a start's offset gives that keyframe.
        val from = Buffer().apply { write(bytes, contents.starts[1].offset.toInt(), bytes.size) }
        val keyframe = assertIs<FootageItem.Video>(FootageFile.read(from))
        assertEquals(2_000.milliseconds, keyframe.at)
        assertTrue(keyframe.frame.isKeyframe)
    }
}
