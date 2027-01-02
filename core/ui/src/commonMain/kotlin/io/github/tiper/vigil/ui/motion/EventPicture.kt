package io.github.tiper.vigil.ui.motion

import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.ui.feed.StillImage
import io.github.tiper.vigil.ui.feed.decodeStill
import io.github.tiper.vigil.ui.feed.pictureSize

/** An event's picture: [jpeg] once it's read, and whether it's still being [loading]. */
class EventPicture(val jpeg: ByteArray?, val loading: Boolean)

/**
 * The picture of [event], which the log only [load]s when asked: there can be hundreds. Once read,
 * it's no longer [EventPicture.loading], though there may be none, as when its file can't be read.
 */
@Composable
fun eventPicture(event: MotionEvent, load: suspend (MotionEvent) -> ByteArray?): State<EventPicture> =
    // Afresh for another event, as when a happening's latest moves on: the last one's picture isn't this one's.
    key(event.id) {
        produceState(EventPicture(event.jpeg, loading = event.jpeg == null)) {
            if (value.loading) value = EventPicture(load(event), loading = false)
        }
    }

/**
 * The same, small, beside the words that say what it is. Kept in [ThumbnailMemory] once decoded,
 * where [worthKeeping], so a row scrolled away and back shows it at once.
 */
@Composable
fun EventThumbnail(event: MotionEvent, width: Dp, load: suspend (MotionEvent) -> ByteArray?) {
    // The 16:9 box's width is its longest side, so that's the size to decode at.
    val side = with(LocalDensity.current) { width.roundToPx() }
    val thumbnail = key(event.id, side) {
        produceState(ThumbnailMemory.Shared[event.id, side]) {
            if (value != null) return@produceState
            val picture = event.jpeg ?: load(event) ?: return@produceState
            value = decodeStill(picture, side)?.also { if (worthKeeping(it, picture, side)) ThumbnailMemory.Shared[event.id, side] = it }
        }
    }.value
    StillImage(
        bitmap = thumbnail,
        contentDescription = null,
        orientation = event.orientation,
        modifier = Modifier.width(width).aspectRatio(16f / 9).clip(RoundedCornerShape(8.dp)),
    )
}

/**
 * Whether [thumbnail] is small enough to keep: no more than twice [side], or shrunk from [picture]
 * at all. Skia decodes all but a JPEG in full, and a camera's full picture is megabytes.
 */
private fun worthKeeping(thumbnail: ImageBitmap, picture: ByteArray, side: Int): Boolean =
    maxOf(thumbnail.width, thumbnail.height) <= 2 * side || pictureSize(picture)?.let { thumbnail.width < it.width } == true
