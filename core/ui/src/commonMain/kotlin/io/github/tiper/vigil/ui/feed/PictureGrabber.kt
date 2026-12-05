package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.Stable
import androidx.compose.ui.graphics.ImageBitmap

/**
 * Asks the view playing a video for the picture it's showing. Video cameras never hand the shared
 * code a picture of their own: the platform decodes them straight to the screen.
 */
@Stable
class PictureGrabber internal constructor(internal val keyframesAreEnough: Boolean) {
    constructor() : this(keyframesAreEnough = false)

    /** Takes the longest side wanted, where a platform can read less than the whole picture; `null` for all of it. */
    internal var grab: (suspend (Int?) -> ByteArray?)? = null

    /**
     * The picture no longer than the longest side given, straight from the view, where a platform
     * can: making a JPEG only to decode it again is wasted on one that's only kept in memory.
     */
    internal var grabBitmap: (suspend (Int) -> ImageBitmap?)? = null

    /** The current picture as a JPEG at the size the camera sends, or `null` if there is none yet. */
    suspend fun picture(): ByteArray? = grab?.invoke(null)
}
