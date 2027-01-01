package io.github.tiper.vigil.ui.motion

import androidx.compose.ui.graphics.ImageBitmap

/**
 * Events' thumbnails as shown lately, so that a row scrolling back into view shows its picture at
 * once rather than reading and decoding it again. An event's picture never changes, and its id is
 * never given to another. Only ever in memory, and no more than [capacity]. Used from the main thread.
 */
internal class ThumbnailMemory(private val capacity: Int = CAPACITY) {
    private val thumbnails = LinkedHashMap<Pair<String, Int>, ImageBitmap>()

    /** [event]'s thumbnail decoded for a [side]-pixel longest side, if it's still kept. */
    operator fun get(event: String, side: Int): ImageBitmap? {
        val key = event to side
        // Last to go, now that it's shown again.
        return thumbnails.remove(key)?.also { thumbnails[key] = it }
    }

    operator fun set(event: String, side: Int, thumbnail: ImageBitmap) {
        val key = event to side
        thumbnails.remove(key)
        thumbnails[key] = thumbnail
        // The longest unseen goes.
        if (thumbnails.size > capacity) thumbnails.remove(thumbnails.keys.first())
    }

    companion object {
        /**
         * Several screens of rows. On a phone, a 1080p camera's thumbnail is about a quarter of a
         * megabyte on both Android and iOS, so these are at most about 25 MB.
         */
        private const val CAPACITY = 100

        /** The one the app's lists share. */
        val Shared = ThumbnailMemory()
    }
}
