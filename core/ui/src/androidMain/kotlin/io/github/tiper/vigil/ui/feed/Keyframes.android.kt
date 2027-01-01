package io.github.tiper.vigil.ui.feed

import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.YuvImage
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import io.github.tiper.vigil.domain.model.LumaFrame
import io.github.tiper.vigil.domain.service.KeyframeDecoder
import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.VideoFrame
import io.github.tiper.vigil.video.pictureSize
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

actual val platformKeyframeDecoder: KeyframeDecoder = object : KeyframeDecoder {
    /** The device has only so many decoders, and playing video comes first. */
    private val oneAtATime = Mutex()

    override val isAvailable = true

    override suspend fun jpeg(keyframe: VideoFrame): ByteArray? = decoded(keyframe) { it.copy().toJpeg() }

    override suspend fun luma(keyframe: VideoFrame): LumaFrame? = decoded(keyframe) { it.toLuma() }

    /**
     * One decoder for both: the picture is copied while it's open, a row at a time, only if wanted,
     * which few of the keyframes sampled are, and made a JPEG once the decoder is free again.
     */
    override suspend fun decode(keyframe: VideoFrame, wantsPicture: (LumaFrame) -> Boolean): KeyframeDecoder.Decoded? {
        val (luma, picture) = decoded(keyframe) { image ->
            val luma = image.toLuma()
            // A picture that can't be copied is only left out: the motion it shows is already counted.
            luma to if (wantsPicture(luma)) runCatching { image.copy() }.getOrNull() else null
        } ?: return null
        // Nor does a JPEG that can't be made lose the event, or stop the watching for a while.
        return KeyframeDecoder.Decoded(luma, picture?.let { withContext(Dispatchers.Default) { runCatching { it.toJpeg() }.getOrNull() } })
    }

    private suspend fun <T> decoded(keyframe: VideoFrame, read: (Image) -> T): T? = oneAtATime.withLock {
        withContext(Dispatchers.IO) {
            // No decoder free, or a picture it can't handle: the next keyframe may do better.
            runCatching { decode(keyframe, read) }.getOrNull()
        }
    }
}

/** A decoder for one picture. Keeping one between keyframes, seconds apart, would hold it from the video on screen. */
private fun <T> decode(frame: VideoFrame, read: (Image) -> T): T? {
    val (width, height) = pictureSize(frame.codec, frame.sps ?: return null)
    val mime = if (frame.codec == VideoCodec.H265) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
    val format = MediaFormat.createVideoFormat(mime, width, height).apply {
        setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
        setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, frame.annexBSize)
    }
    val decoder = MediaCodec.createDecoderByType(mime)
    try {
        decoder.configure(format, null, null, 0)
        decoder.start()
        val input = decoder.dequeueInputBuffer(TIMEOUT_US)
        if (input < 0) return null
        val buffer = decoder.getInputBuffer(input)!!.apply { clear() }
        frame.writeAnnexB(buffer::put)
        // Nothing follows it, so the decoder has no reason to hold the picture back.
        decoder.queueInputBuffer(input, 0, buffer.position(), 0, MediaCodec.BUFFER_FLAG_KEY_FRAME or MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        val info = MediaCodec.BufferInfo()
        repeat(MAX_POLLS) {
            val output = decoder.dequeueOutputBuffer(info, TIMEOUT_US)
            if (output >= 0) {
                val image = decoder.getOutputImage(output) ?: return null
                // Once read, a failure to let go of the picture or decoder mustn't throw away what was read.
                return try { read(image) } finally { runCatching { image.close() } }
            }
        }
        return null
    } finally {
        runCatching { decoder.release() }
    }
}

/** The picture's brightness in [LUMA_CELL]-wide squares, copying the luma a row at a time rather than a pixel. */
private fun Image.toLuma(): LumaFrame {
    val crop = cropRect
    val cells = LumaCells(crop.width(), crop.height())
    if (cells.width == 0) return cells.frame()
    val plane = planes[0]
    val y = plane.buffer
    val stride = plane.pixelStride
    val row = ByteArray((cells.width * LUMA_CELL - 1) * stride + 1)
    for (line in 0 until cells.height * LUMA_CELL) {
        y.position((crop.top + line) * plane.rowStride + crop.left * stride)
        y.get(row)
        cells.addRow(line, row, pixelStride = stride)
    }
    return cells.frame()
}

/** One plane's rows as the decoder laid them out, less what's cropped: [stride] bytes from one pixel to the next. */
private class PlaneCopy(val bytes: ByteArray, val rowLength: Int, val stride: Int)

/** Copies [rows] rows of [columns] pixels from [left], [top], each row in one go. */
private fun Image.Plane.copy(left: Int, top: Int, columns: Int, rows: Int): PlaneCopy {
    val rowLength = (columns - 1) * pixelStride + 1
    val bytes = ByteArray(rows * rowLength)
    val source = buffer
    for (row in 0 until rows) {
        source.position((top + row) * rowStride + left * pixelStride)
        source.get(bytes, row * rowLength, rowLength)
    }
    return PlaneCopy(bytes, rowLength, pixelStride)
}

/** A copy of the picture's three planes, to outlive the [Image]. */
private class Picture(val y: PlaneCopy, val u: PlaneCopy, val v: PlaneCopy, val width: Int, val height: Int) {
    /** Through NV21, the one layout [YuvImage] reads for planar YUV 4:2:0; `null` when the encoder fails. */
    fun toJpeg(): ByteArray? {
        val chromaWidth = (width + 1) / 2
        val chromaHeight = (height + 1) / 2
        val nv21 = ByteArray(width * height + 2 * chromaWidth * chromaHeight)
        var at = 0
        for (row in 0 until height) {
            val from = row * y.rowLength
            if (y.stride == 1) {
                y.bytes.copyInto(nv21, at, from, from + width)
                at += width
            } else {
                for (column in 0 until width) nv21[at++] = y.bytes[from + column * y.stride]
            }
        }
        for (row in 0 until chromaHeight) {
            for (column in 0 until chromaWidth) {
                nv21[at++] = v.bytes[row * v.rowLength + column * v.stride]
                nv21[at++] = u.bytes[row * u.rowLength + column * u.stride]
            }
        }
        // The encoder can fail without throwing, leaving a picture that can't be shown.
        val jpeg = ByteArrayOutputStream()
        val made = YuvImage(nv21, ImageFormat.NV21, width, height, null).compressToJpeg(Rect(0, 0, width, height), JPEG_QUALITY, jpeg)
        return if (made) jpeg.toByteArray() else null
    }
}

private fun Image.copy(): Picture {
    val crop = cropRect
    val (luma, u, v) = planes
    val columns = (crop.width() + 1) / 2
    val rows = (crop.height() + 1) / 2
    return Picture(
        y = luma.copy(crop.left, crop.top, crop.width(), crop.height()),
        u = u.copy(crop.left / 2, crop.top / 2, columns, rows),
        v = v.copy(crop.left / 2, crop.top / 2, columns, rows),
        width = crop.width(),
        height = crop.height(),
    )
}

private const val TIMEOUT_US = 100_000L
private const val MAX_POLLS = 20
private const val JPEG_QUALITY = 80
