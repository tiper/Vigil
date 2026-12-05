package io.github.tiper.vigil.ui.feed

import io.github.tiper.vigil.domain.model.LumaFrame
import io.github.tiper.vigil.domain.service.KeyframeDecoder
import io.github.tiper.vigil.video.VideoFrame
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

actual val platformKeyframeDecoder: KeyframeDecoder = object : KeyframeDecoder {
    override val isAvailable: Boolean get() = Codec.available

    override suspend fun jpeg(keyframe: VideoFrame): ByteArray? = decoded(keyframe) { it.picture()?.use { picture -> picture.jpeg() } }

    override suspend fun luma(keyframe: VideoFrame): LumaFrame? = decoded(keyframe) { it.luma() }

    private suspend fun <T> decoded(keyframe: VideoFrame, read: (VideoDecoder) -> T?): T? = withContext(Dispatchers.IO) {
        VideoDecoder.open(keyframe.codec)?.use { decoder -> if (decoder.decode(keyframe, last = true)) read(decoder) else null }
    }
}

/**
 * The picture's brightness in [LUMA_CELL]-wide squares: scaled down to one pixel a square, which
 * averages it, rather than turned into a whole picture and a JPEG to read that from.
 */
internal fun VideoDecoder.luma(): LumaFrame? {
    val columns = width / LUMA_CELL
    val rows = height / LUMA_CELL
    if (columns == 0 || rows == 0) return null
    val bgra = picture(columns, rows)?.use { it.readPixels() } ?: return null
    return LumaFrame(columns, rows, IntArray(columns * rows) { pixel ->
        val at = pixel * 4
        // As a JPEG would weigh them (BT.601).
        (29 * (bgra[at].toInt() and 0xFF) + 150 * (bgra[at + 1].toInt() and 0xFF) + 77 * (bgra[at + 2].toInt() and 0xFF)) shr 8
    })
}
