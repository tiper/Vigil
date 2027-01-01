package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.VideoFrame
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.CoreFoundation.CFRelease
import platform.CoreMedia.CMBlockBufferCopyDataBytes
import platform.CoreMedia.CMBlockBufferGetDataLength
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/** The block buffer VideoToolbox gets holds exactly what [VideoFrame.lengthPrefixed] makes. */
@OptIn(ExperimentalForeignApi::class)
class BlockBufferTest {
    private val empty = ByteArray(0)

    @Test
    fun holdsTheH264PictureData() {
        val sei = byteArrayOf(0x06, 5, 4)
        val frame = VideoFrame(
            listOf(byteArrayOf(0x67, 1, 2), byteArrayOf(0x68, 3), empty, sei, byteArrayOf(0x65, 7, 8, 9), ByteArray(300) { 0x41 }),
            0,
            isKeyframe = true,
        )
        assertContentEquals(frame.lengthPrefixed(), blockBytes(frame))
    }

    @Test
    fun holdsTheH265PictureData() {
        val frame = VideoFrame(
            listOf(byteArrayOf(0x40, 1), byteArrayOf(0x42, 1), byteArrayOf(0x44, 1), empty, byteArrayOf(0x4E, 1, 5), byteArrayOf(0x26, 1, 2), ByteArray(70_000) { 0x02 }),
            0,
            isKeyframe = true,
            VideoCodec.H265,
        )
        assertContentEquals(frame.lengthPrefixed(), blockBytes(frame))
    }

    @Test
    fun noPictureMakesNoBuffer() {
        assertNull(blockBuffer(VideoFrame(listOf(byteArrayOf(0x67, 1), empty), 0, isKeyframe = false)))
    }

    private fun blockBytes(frame: VideoFrame): ByteArray {
        val block = assertNotNull(blockBuffer(frame))
        try {
            val size = CMBlockBufferGetDataLength(block)
            assertEquals(frame.lengthPrefixedSize.toULong(), size)
            val out = ByteArray(size.toInt())
            out.usePinned { assertEquals(0, CMBlockBufferCopyDataBytes(block, 0u, size, it.addressOf(0))) }
            return out
        } finally {
            CFRelease(block)
        }
    }
}
