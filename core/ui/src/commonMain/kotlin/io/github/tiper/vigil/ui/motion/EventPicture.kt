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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.ui.feed.JpegImage

/** The picture of [event], which the log only [load]s when asked: there can be hundreds. */
@Composable
fun eventPicture(event: MotionEvent, load: suspend (MotionEvent) -> ByteArray?): State<ByteArray?> =
    // Afresh for another event, as when a happening's latest moves on: the last one's picture isn't this one's.
    key(event.id) { produceState(event.jpeg) { if (value == null) value = load(event) } }

/** The same, small, beside the words that say what it is. */
@Composable
fun EventThumbnail(event: MotionEvent, width: Dp, load: suspend (MotionEvent) -> ByteArray?) {
    val jpeg = eventPicture(event, load).value
    JpegImage(
        jpeg = jpeg,
        contentDescription = null,
        orientation = event.orientation,
        modifier = Modifier.width(width).aspectRatio(16f / 9).clip(RoundedCornerShape(8.dp)),
    )
}
