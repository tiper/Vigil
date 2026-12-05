package io.github.tiper.vigil.rtsp

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

/**
 * The bytes here were read against the FLAC specification by hand, field by field, and the whole
 * thing was checked the other way round as well: a second of a 440 Hz tone written through
 * [Flac.streamInfo] and [Flac.frame], handed to ffmpeg, came back as exactly the PCM that went in.
 * These tests are what keeps that true, since nothing else here would notice a shifted bit.
 */
class FlacTest {
    private fun hex(bytes: ByteArray) = bytes.joinToString(" ") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    @Test
    fun streamInfoSaysTheRateChannelsAndDepth() {
        val info = Flac.streamInfo(48000, channels = 2)

        assertEquals(38, info.size, "4 bytes of block header and 34 of STREAMINFO")
        assertEquals("80 00 00 22", hex(info.copyOfRange(0, 4)), "last metadata block, type 0, 34 bytes")
        assertEquals("00 10 ff ff", hex(info.copyOfRange(4, 8)), "blocks of 16 to 65535 samples")
        assertEquals("00 00 00 00 00 00", hex(info.copyOfRange(8, 14)), "smallest and largest frame unknown")
        // 20 bits of rate, 3 of channels - 1, 5 of depth - 1, then 36 bits of length.
        val packed = info.copyOfRange(14, 22).fold(0L) { acc, byte -> (acc shl 8) or (byte.toLong() and 0xFF) }
        assertEquals(48000L, packed ushr 44)
        assertEquals(1L, (packed ushr 41) and 0b111, "channels - 1")
        assertEquals(15L, (packed ushr 36) and 0b11111, "16 bits per sample")
        assertEquals(0L, packed and 0xFFFFFFFFFL, "length unknown, which a live stream has no way to know")
        assertContentEquals(ByteArray(16), info.copyOfRange(22, 38), "no MD5 of the audio")
    }

    @Test
    fun aFrameHoldsItsSamplesBigEndianWithBothChecksums() {
        // Two samples, 1 and 32767, as little-endian PCM: FLAC stores them the other way round.
        val frame = Flac.frame(byteArrayOf(0x01, 0x00, 0xFF.toByte(), 0x7F), sampleRate = 8000, channels = 1, firstSample = 0)

        assertEquals(
            "ff f9 74 08 00 00 01 bb 02 00 01 7f ff 71 29",
            hex(frame),
            "sync + variable block size, 8 kHz, mono 16-bit, frame 0, 2 samples, CRC-8, " +
                "verbatim subframe, the samples big-endian, CRC-16",
        )
    }

    @Test
    fun framesAreNumberedBySampleInFlacsOwnUtf8() {
        // Frame numbers run past a byte quickly at 48 kHz, and a wrong length here moves every
        // field after it: the frame would decode as noise, or not at all.
        assertEquals("ff f9 74 08 00", hex(Flac.frame(ByteArray(4), 8000, 1, 0).copyOfRange(0, 5)))
        assertEquals("ff f9 74 08 c2 80", hex(Flac.frame(ByteArray(4), 8000, 1, 0x80).copyOfRange(0, 6)))
        assertEquals("ff f9 74 08 e1 88 b4", hex(Flac.frame(ByteArray(4), 8000, 1, 0x1234).copyOfRange(0, 7)))
    }

    @Test
    fun interleavedChannelsAreSplitIntoASubframeEach() {
        // Left 1, right 2; then left 3, right 4. Each channel becomes its own run of samples.
        val pcm = byteArrayOf(1, 0, 2, 0, 3, 0, 4, 0)
        val frame = Flac.frame(pcm, sampleRate = 48000, channels = 2, firstSample = 0)

        val subframes = hex(frame.copyOfRange(8, frame.size - 2))
        assertEquals("02 00 01 00 03 02 00 02 00 04", subframes, "left 1 and 3, then right 2 and 4")
        assertEquals(2, Flac.samples(pcm, channels = 2))
    }

    @Test
    fun aRateFlacHasNoCodeForDefersToTheStreamInfo() {
        // 11025 isn't one of the rates the header can name, so the code is 0: "see STREAMINFO".
        assertEquals("ff f9 70 08", hex(Flac.frame(ByteArray(2), sampleRate = 11025, channels = 1, firstSample = 0).copyOfRange(0, 4)))
        assertEquals("ff f9 74 08", hex(Flac.frame(ByteArray(2), sampleRate = 8000, channels = 1, firstSample = 0).copyOfRange(0, 4)))
    }
}
