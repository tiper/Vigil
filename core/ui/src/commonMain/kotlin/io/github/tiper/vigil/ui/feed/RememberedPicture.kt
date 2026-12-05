package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The newest JPEG of a camera that sends them: not state, nothing redraws for it. */
internal class RecentJpeg {
    var jpeg: ByteArray? = null
}

/**
 * Keeps a small copy of the picture every so often and as the screen is left, for the next screen that opens on this camera.
 *
 * @param drawn how large the picture is here, which is as large as the copy gets.
 */
@Composable
internal fun RememberPicture(key: String, source: PictureGrabber, recent: RecentJpeg, drawn: DrawnSize) {
    // From the start again for another feed: its pictures, not the last one's.
    LaunchedEffect(key, source, recent) {
        // Not all at once: on a wall, each one is work on the main thread.
        delay(FIRST_REMEMBERED + Random.nextLong(REMEMBER_SPREAD.inWholeMilliseconds).milliseconds)
        while (true) {
            keepPicture(key, source, recent, rememberedSide(drawn.longestSide))
            delay(REMEMBER_EVERY)
        }
    }
    val scope = rememberCoroutineScope()
    // Finishes even if the view goes meanwhile: it's the picture coming back to this screen will start from.
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { scope.launch(NonCancellable) { keepPicture(key, source, recent, rememberedSide(drawn.longestSide)) } }
}

/**
 * The longest side to remember a picture at, [drawn] pixels long here: about what it's shown at.
 * A wall of sixteen would otherwise read back, and keep, sixteen pictures a screen wide. Never tiny,
 * though: the viewer opens on it full screen.
 */
internal fun rememberedSide(drawn: Int): Int =
    if (drawn > 0) drawn.coerceIn(SMALLEST_REMEMBERED, PictureMemory.LONGEST_SIDE) else PictureMemory.LONGEST_SIDE

private suspend fun keepPicture(key: String, source: PictureGrabber, recent: RecentJpeg, side: Int) {
    val small = recent.jpeg?.let { small(it, side) }
        ?: source.grabBitmap?.invoke(side)
        ?: source.grab?.invoke(side)?.let { small(it, side) }
    if (small != null) PictureMemory[key] = small
}

private suspend fun small(jpeg: ByteArray, side: Int): ImageBitmap? =
    withContext(Dispatchers.Default) { runCatching { decodeFrame(jpeg, side) }.getOrNull() }

private const val SMALLEST_REMEMBERED = 640
private val FIRST_REMEMBERED = 1.5.seconds
private val REMEMBER_SPREAD = 3.seconds
private val REMEMBER_EVERY = 30.seconds
