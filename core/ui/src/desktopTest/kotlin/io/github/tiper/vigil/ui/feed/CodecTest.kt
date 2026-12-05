package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.video.AudioFormat
import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.VideoFrame
import kotlin.io.encoding.Base64
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertTrue
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Color

/**
 * Needs the native library; skipped without it. Set VIGIL_CODEC to it, e.g.
 * desktopApp/build/appResources/common/libvigilcodec.dylib. The streams are one solid 64×36 picture
 * and a 1 kHz tone, made with ffmpeg. RED and BLUE are encoded as a file is, with pictures to be put
 * back in order, so a decoder holds theirs until told nothing follows; LIVE is encoded as a camera
 * sends, each picture ready as it arrives.
 */
class CodecTest {
    @Test
    fun loadsTheLibrary() {
        if (System.getenv("VIGIL_CODEC") != null) assertTrue(Codec.available)
    }

    @Test
    fun decodesH264() {
        if (Codec.available) assertPicture(VideoCodec.H264, RED, expected = Color.RED)
    }

    @Test
    fun decodesH265() {
        if (Codec.available) assertPicture(VideoCodec.H265, BLUE, expected = Color.BLUE)
    }

    @Test
    fun aLiveFrameGivesItsPictureAtOnce() {
        if (!Codec.available) return
        VideoDecoder.open(VideoCodec.H264)!!.use { decoder ->
            assertTrue(decoder.decode(frame(VideoCodec.H264, LIVE)), "no picture")
            assertEquals(64 to 36, decoder.width to decoder.height)
        }
    }

    @Test
    fun scalesThePicture() {
        if (!Codec.available) return
        VideoDecoder.open(VideoCodec.H264)!!.use { decoder ->
            assertTrue(decoder.decode(frame(VideoCodec.H264, RED), last = true))
            val picture = assertNotNull(decoder.picture(16, 9))
            assertEquals(16 to 9, picture.width to picture.height)
        }
    }

    @Test
    fun eachPictureIsItsOwnAndNeverChanges() {
        if (!Codec.available) return
        VideoDecoder.open(VideoCodec.H264)!!.use { decoder ->
            assertNull(decoder.picture())
            assertTrue(decoder.decode(frame(VideoCodec.H264, RED), last = true))
            val first = assertNotNull(decoder.picture())
            val second = assertNotNull(decoder.picture())
            assertNotSame(first, second)
            // Drawn without being copied first.
            assertTrue(first.isImmutable && second.isImmutable)
        }
    }

    @Test
    fun aPictureAskedForComesAtItsOwnSizeWhateverIsDrawn() = runBlocking {
        if (!Codec.available) return@runBlocking
        val requests = PictureRequests()
        val shown = Channel<ImageBitmap>(Channel.UNLIMITED)
        // A camera that sends one picture and then nothing: asking mustn't wait for the next.
        val frames = flow {
            emit(frame(VideoCodec.H264, LIVE))
            awaitCancellation()
        }
        val decoding = launch(Dispatchers.IO) { decodePictures(frames, DrawnSize().apply { longestSide = 16 }, requests, shown) }
        shown.receive()
        // A snapshot: as the camera sends it.
        val full = assertNotNull(requests.ask(null))
        assertEquals(64 to 36, full.width to full.height)
        // One to remember the camera by: no bigger than needed.
        val small = assertNotNull(requests.ask(16))
        assertEquals(16 to 9, small.width to small.height)
        decoding.cancelAndJoin()
        // Nothing decoding: no picture, rather than waiting for good.
        assertNull(requests.ask(null))
    }

    @Test
    fun anAskGivenUpOnTakesNoAnswer() = runBlocking {
        val requests = PictureRequests()
        val asking = launch(start = CoroutineStart.UNDISPATCHED) { requests.ask(null) }
        val request = requests.waiting.receive()
        asking.cancelAndJoin()
        // The decoder closes a picture it can't hand over, rather than leaving it for nobody.
        assertFalse(request.answer.isActive)
    }

    @Test
    fun aLongerFrameBeforeLeavesNothingBehind() {
        if (!Codec.available) return
        VideoDecoder.open(VideoCodec.H264)!!.use { decoder ->
            // Its bytes stay in the buffer past the end of the keyframe that follows.
            decoder.decode(VideoFrame(listOf(ByteArray(4096) { 0x41 }), 0, isKeyframe = false))
            assertTrue(decoder.decode(frame(VideoCodec.H264, RED), last = true), "no picture")
            assertEquals(64 to 36, decoder.width to decoder.height)
        }
    }

    @Test
    fun aDamagedFrameGivesNoPicture() {
        if (!Codec.available) return
        VideoDecoder.open(VideoCodec.H264)!!.use { decoder ->
            assertFalse(decoder.decode(VideoFrame(listOf(ByteArray(32) { 0x41 }), 0, isKeyframe = false), last = true))
        }
    }

    @Test
    fun turnsKeyframesIntoJpegs() = runBlocking {
        if (!Codec.available) return@runBlocking
        val jpeg = assertNotNull(platformKeyframeDecoder.jpeg(frame(VideoCodec.H264, RED)))
        assertEquals(0xFF.toByte() to 0xD8.toByte(), jpeg[0] to jpeg[1])
    }

    @Test
    fun readsTheBrightnessOfKeyframes() = runBlocking {
        if (!Codec.available) return@runBlocking
        val luma = assertNotNull(platformKeyframeDecoder.luma(frame(VideoCodec.H264, RED)))
        // 64 × 36 in squares of eight, all of them red: about 0.3 of full brightness.
        assertEquals(8 to 4, luma.width to luma.height)
        assertTrue(luma.values.all { it in 60..100 }, luma.values.joinToString())
    }

    @Test
    fun decodesAac() {
        if (!Codec.available) return
        AudioDecoder.open(AudioFormat.Aac(16000, 1, AAC_CONFIG))!!.use { decoder ->
            val pcm = TONE.map(Base64::decode).mapNotNull(decoder::decode)
            assertEquals(16000 to 1, decoder.sampleRate to decoder.channels)
            assertTrue(pcm.all { it.size == AAC_SAMPLES * 2 })
            assertTrue(pcm.any { samples -> samples.any { abs(it.toInt()) > 16 } }, "silence")
        }
    }

    @Test
    fun decodesOpus() {
        if (!Codec.available) return
        AudioDecoder.open(AudioFormat.Opus(2))!!.use { decoder ->
            val pcm = OPUS.map(Base64::decode).mapNotNull(decoder::decode)
            assertEquals(48000 to 2, decoder.sampleRate to decoder.channels)
            assertTrue(pcm.all { it.size == 960 * 2 * 2 })
            assertTrue(pcm.any { samples -> samples.any { abs(it.toInt()) > 16 } }, "silence")
        }
    }

    @Test
    fun listensToEverySortOfSound() {
        if (!Codec.available) return
        platformSoundDecoder.open().use { sound ->
            val pcm = AudioChunk(AudioFormat.Pcm16(8000, 1), ByteArray(320))
            assertTrue(sound.decode(pcm) === pcm)
            val aac = TONE.mapNotNull { sound.decode(AudioChunk(AudioFormat.Aac(16000, 1, AAC_CONFIG), Base64.decode(it))) }
            assertEquals(AudioFormat.Pcm16(16000, 1), aac.first().format)
            // And again after switching format, as a camera that reconnects may.
            val opus = OPUS.mapNotNull { sound.decode(AudioChunk(AudioFormat.Opus(2), Base64.decode(it))) }
            assertEquals(AudioFormat.Pcm16(48000, 2), opus.first().format)
        }
    }

    @Test
    fun playsEverySortOfSound() {
        Speaker().use { speaker ->
            speaker.play(AudioChunk(AudioFormat.Pcm16(8000, 1), ByteArray(320)))
            speaker.play(AudioChunk(AudioFormat.Pcm16(44100, 2), ByteArray(1764)))
            speaker.play(AudioChunk(AudioFormat.Aac(16000, 1, AAC_CONFIG), Base64.decode(TONE[0])))
            speaker.play(AudioChunk(AudioFormat.Opus(2), Base64.decode(OPUS[0])))
        }
    }

    private fun frame(codec: VideoCodec, nals: List<String>) = VideoFrame(nals.map(Base64::decode), 0, isKeyframe = true, codec)

    private fun assertPicture(codec: VideoCodec, nals: List<String>, expected: Int) {
        VideoDecoder.open(codec)!!.use { decoder ->
            assertTrue(decoder.decode(frame(codec, nals), last = true), "no picture")
            assertEquals(64 to 36, decoder.width to decoder.height)
            val pixel = assertNotNull(decoder.picture()).getColor(32, 18)
            for (shift in listOf(16, 8, 0)) {
                assertTrue(abs((pixel ushr shift and 0xFF) - (expected ushr shift and 0xFF)) < 32, pixel.toUInt().toString(16))
            }
        }
    }

    private companion object {
        const val AAC_SAMPLES = 1024

        /** AAC-LC, 16 kHz, mono. */
        val AAC_CONFIG = byteArrayOf(0x14, 0x08)

        val RED = listOf(
            "Z2QACqxyBER/nwEQAAADABAAAAMAIPEiWEY=",
            "aOhDjxMhMA==",
            "ZYiBAAL5z/7ugr4FNs0QPwcsKsvJ+Zz46oL00L6dDupUQrYoBcbB",
        )

        /** Red too, from `-tune zerolatency`: no picture waits for a later one. */
        val LIVE = listOf(
            "Z2QACqyyCP8+AiAAAAMAIAAABlHiRMk=",
            "aOvDyyLA",
            "ZYiEBL/+6Mn8yysv49Q3s0Yps0mnHMI9HSP+uQdmS8ghwWLB",
        )
        val BLUE = listOf(
            "QAEMAf//AWAAAAMAkAAAAwAAAwAelZgJ",
            "QgEBAWAAAAMAkAAAAwAAAwAeoCCCn3llZrkyvAWgIAAAAwAgAAADACE=",
            "RAHBc9CJ",
            "KAGvE4D1JKP/8ZlFf8V2r+C6/cVVuyskdcXA",
        )
        val OPUS = listOf(
            "eIJZosfzllfqtmAAAGI8qUBpqBjnzKpT8aIRt+J4WApnih8IvjmryJhrze5QyVrj0ncUoEaAwcI22UkjpW1LtIadvg5Tbv8BwzvhIUn3MdHz++Hr8VGzxTeZrBT+QINoWnlAcr4=",
            "eJxeIhZPILo5alKCpBx6OFu6A8YxSj36iM3BtjfGq+V7MZ3F8I1JaOPV1EgtG8LG6kBvI/fiuDg+f8f4iNvrNk6KuSq7jbA=",
            "eJol0yxBPeEUImqoIdYv/NFxlIxsZo3oIHoElltgtP7F2seDi+z7UI2m4qvNctvxN1M2VqTeFsH8pofLfWbPlUnVX/Y=",
            "eJm/L6RBF/Y+izEk4Cp9bN/vzcEtdROrkzitimcX1B3D/kZttDqmrGUSFmtrkT/CT8uy37DONv6JRHy31mz5VJ0qu432",
        )
        val TONE = listOf(
            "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",
        )
    }
}
