package io.github.tiper.vigil.ui.feed

import androidx.compose.ui.graphics.ImageBitmap

/**
 * Each camera's recent picture, so that a screen opening on a camera starts from it rather than
 * from black while the stream restarts. Only ever in memory: the camera's next picture is what
 * counts. Used from the main thread.
 */
internal object PictureMemory {
    /** The most a picture is kept at: about a phone's width, as it fills the screen until the video takes over. Megabytes each at that, so only a few are kept. */
    const val LONGEST_SIDE = 1280

    /** Enough for a full 4×4 wall to keep its own pictures. */
    private const val CAPACITY = 16

    private val pictures = LinkedHashMap<String, ImageBitmap>()

    operator fun get(camera: String): ImageBitmap? = pictures[camera]

    operator fun set(camera: String, picture: ImageBitmap) {
        pictures.remove(camera)
        pictures[camera] = picture
        if (pictures.size > CAPACITY) pictures.remove(pictures.keys.first())
    }
}

/** The width over the height of [camera]'s recent picture, as it comes from the camera. */
fun pictureAspect(camera: String): Float? = PictureMemory[camera]?.let { it.width.toFloat() / it.height }
