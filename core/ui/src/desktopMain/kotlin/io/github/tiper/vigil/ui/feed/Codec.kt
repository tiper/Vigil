package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.video.AudioFormat
import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.VideoFrame
import java.io.File
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo

/** FFmpeg's decoders, in the native library the app carries (desktopApp/native). */
internal object Codec {
    /** False where this build has no such library: RTSP cameras then say they can't play. */
    val available: Boolean = runCatching { System.load(libraryFile().path) }.isSuccess

    private fun libraryFile(): File {
        System.getenv("VIGIL_CODEC")?.let { return File(it) } // For the tests.
        return File(System.getProperty("compose.application.resources.dir"), System.mapLibraryName("vigilcodec"))
    }

    @JvmStatic external fun videoOpen(hevc: Boolean): Long

    /** Decodes the first [length] bytes of [annexB]. */
    @JvmStatic external fun videoDecode(handle: Long, annexB: ByteArray, length: Int, last: Boolean): Int

    @JvmStatic external fun videoPixels(handle: Long, pixels: Long, rowBytes: Int, width: Int, height: Int): Boolean

    @JvmStatic external fun videoClose(handle: Long)

    @JvmStatic external fun audioOpen(aacConfig: ByteArray?): Long

    @JvmStatic external fun audioDecode(handle: Long, frame: ByteArray): ByteArray?

    @JvmStatic external fun audioSampleRate(handle: Long): Int

    @JvmStatic external fun audioChannels(handle: Long): Int

    @JvmStatic external fun audioClose(handle: Long)
}

/** Decodes one stream's frames, on the computer's hardware where it can. Used by one thread at a time. */
internal class VideoDecoder private constructor(private val handle: Long) : AutoCloseable {
    /** Each frame in turn, as FFmpeg takes it: one buffer, grown as needed, rather than a new one a frame. */
    private var annexB = ByteArray(0)

    var width = 0
        private set
    var height = 0
        private set

    /**
     * @param last nothing follows [frame], so the decoder has no reason to hold its picture back.
     * @return whether this gave a new picture, which [picture] can then read.
     */
    fun decode(frame: VideoFrame, last: Boolean = false): Boolean {
        val length = frame.annexBSize
        if (annexB.size < length) annexB = ByteArray(length + length / 2)
        var at = 0
        frame.writeAnnexB { bytes ->
            bytes.copyInto(annexB, at)
            at += bytes.size
        }
        val size = Codec.videoDecode(handle, annexB, length, last)
        if (size == 0) return false
        width = size ushr 16
        height = size and 0xFFFF
        return true
    }

    /**
     * The newest picture, scaled to [width] by [height], in a bitmap of its own that never changes:
     * Skia copies one that still could each time it's drawn, on the main thread, which costs more
     * than making a new one here. The JVM can't see the memory behind it and wouldn't hurry to free
     * it, so whoever shows pictures one after another closes each when done with it.
     */
    fun picture(width: Int = this.width, height: Int = this.height): Bitmap? {
        if (width <= 0 || height <= 0) return null
        val bitmap = Bitmap()
        val written = bitmap.allocPixels(ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)) &&
            bitmap.peekPixels()?.use { Codec.videoPixels(handle, it.addr, bitmap.rowBytes, width, height) } == true
        if (!written) {
            bitmap.close()
            return null
        }
        bitmap.setImmutable()
        return bitmap
    }

    override fun close() = Codec.videoClose(handle)

    companion object {
        /** A decoder for [codec], or `null` if none would start. */
        fun open(codec: VideoCodec): VideoDecoder? {
            if (!Codec.available) return null
            return Codec.videoOpen(codec == VideoCodec.H265).takeIf { it != 0L }?.let(::VideoDecoder)
        }
    }
}

/** Decodes AAC or Opus to 16-bit PCM, its channels interleaved. */
internal class AudioDecoder private constructor(private val handle: Long) : AutoCloseable {
    val sampleRate: Int get() = Codec.audioSampleRate(handle)
    val channels: Int get() = Codec.audioChannels(handle)

    fun decode(frame: ByteArray): ByteArray? = Codec.audioDecode(handle, frame)

    override fun close() = Codec.audioClose(handle)

    companion object {
        /** A decoder for [format], or `null` if none would start. */
        fun open(format: AudioFormat.Compressed): AudioDecoder? {
            if (!Codec.available) return null
            val aacConfig = when (format) {
                is AudioFormat.Aac -> format.config
                is AudioFormat.Opus -> null
            }
            return Codec.audioOpen(aacConfig).takeIf { it != 0L }?.let(::AudioDecoder)
        }
    }
}

internal fun Bitmap.jpeg(): ByteArray? = Image.makeFromBitmap(this).use { it.encodeToData(EncodedImageFormat.JPEG, 92)?.bytes }
