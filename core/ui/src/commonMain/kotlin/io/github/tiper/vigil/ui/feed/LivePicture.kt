package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.toSize
import kotlin.math.roundToInt

/**
 * The newest picture, read only while drawing, so that a new one doesn't recompose or lay anything out.
 *
 * @param ring told what's shown and drawn, where pictures are decoded into bitmaps used before.
 */
internal class LivePicture(val ring: FrameRing<ImageBitmap>? = null) : Painter() {
    var bitmap by mutableStateOf<ImageBitmap?>(null)
        private set
    private var bitmapSize by mutableStateOf(IntSize.Zero)

    override val intrinsicSize: Size get() = bitmapSize.toSize()

    fun show(picture: ImageBitmap) {
        ring?.shown(picture)
        bitmap = picture
        bitmapSize = IntSize(picture.width, picture.height)
    }

    override fun DrawScope.onDraw() {
        bitmap?.let {
            ring?.drawn(it)
            drawImage(it, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()))
        }
    }
}
