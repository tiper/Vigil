package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntSize
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.video.VideoFrame
import io.github.tiper.vigil.video.isParameterSet
import io.github.tiper.vigil.video.pictureSize
import io.github.tiper.vigil.video.sps
import io.github.tiper.vigil.video.typeOf
import kotlin.concurrent.Volatile
import kotlinx.coroutines.flow.Flow

/**
 * Decodes and shows H.264 or H.265 [frames] with the platform's hardware decoder, keeping the
 * picture's aspect ratio. Starts at the first keyframe.
 *
 * @param zoom read as the picture is drawn, so that zooming doesn't recompose this.
 * @param grabber given the means to read the current picture while this is showing.
 * @param onPicture told once a picture is showing, which takes until the first keyframe is decoded.
 */
@Composable
internal expect fun VideoFrameView(
    frames: Flow<VideoFrame>,
    orientation: PictureOrientation,
    zoom: () -> Zoom,
    grabber: PictureGrabber,
    onPicture: () -> Unit,
    /**
     * Whether to show every picture; otherwise, on Android, every picture while they're small or the
     * decoder has room for it, and a keyframe now and then when it hasn't. Elsewhere every picture is shown.
     */
    smooth: Boolean,
    modifier: Modifier = Modifier,
)

/** [onPicture], passed on only the first time for [frames]: a picture showing is news once, not every frame. */
@Composable
internal fun rememberFirstPicture(frames: Flow<VideoFrame>, onPicture: () -> Unit): () -> Unit {
    val current by rememberUpdatedState(onPicture)
    return remember(frames) {
        var told = false
        {
            if (!told) {
                told = true
                current()
            }
        }
    }
}

/**
 * How much of a picture can be seen: a wall tile shows far fewer pixels than the camera sends. Not
 * state, as a new size matters from the next frame on, and read by whatever is decoding, off the main thread.
 */
internal class DrawnSize {
    @Volatile
    var longestSide = 0

    @Volatile
    var zoomed = false

    /** The longest side worth decoding; `0` for all of it. */
    val needed: Int get() = if (zoomed) 0 else longestSide
}

/** Keeps [DrawnSize.zoomed] up to date with [zoom], which only matters when it goes in or out. */
@Composable
internal fun DrawnSize.Follow(zoom: () -> Zoom) {
    LaunchedEffect(this, zoom) { snapshotFlow { zoom().isZoomed }.collect { zoomed = it } }
}

/** This size, scaled down if needed so that neither side is longer than [longestSide]. */
internal fun IntSize.fitting(longestSide: Int?): IntSize {
    val longest = maxOf(width, height)
    if (longestSide == null || longest <= longestSide) return this
    return IntSize(maxOf(1, width * longestSide / longest), maxOf(1, height * longestSide / longest))
}

/** The biggest picture any of this keyframe's SPS codes, as a decoder is given them all; `0 to 0` for none. */
internal fun VideoFrame.biggestPicture(): Pair<Int, Int> =
    everyParameterSet().filter { codec.typeOf(it) == codec.sps }.map { pictureSize(codec, it) }.maxByOrNull { (width, height) -> width.toLong() * height } ?: (0 to 0)

/** Every parameter set the decoder is given, leaving out empty units: a recording keeps those, and they have no type to read. */
private fun VideoFrame.everyParameterSet(): List<ByteArray> = nals.filter { it.isNotEmpty() && codec.isParameterSet(it) }

/** Spots new stream parameters (the first keyframe, or the camera changing resolution or codec), which need a new decoder. */
internal class ParameterSets {
    private var current: List<ByteArray>? = null

    /** The keyframe's [VideoFrame.parameterSets] when any parameter set it carries differs from the last keyframe's, otherwise `null`. */
    fun changed(frame: VideoFrame): List<ByteArray>? {
        if (!frame.isKeyframe) return null
        val sets = frame.parameterSets ?: return null
        // Not just the first of each: the decoder is given them all, and any SPS can be over 8K.
        val all = frame.everyParameterSet()
        current?.let { old -> if (old.size == all.size && old.indices.all { old[it].contentEquals(all[it]) }) return null }
        current = all
        return sets
    }

    /** Forgets the last parameter sets, so the next keyframe starts a new decoder. */
    fun reset() {
        current = null
    }
}
