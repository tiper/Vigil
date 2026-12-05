package io.github.tiper.vigil.ui.feed

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.video.VideoFrame
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.skia.Bitmap

@Composable
internal actual fun VideoFrameView(
    frames: Flow<VideoFrame>,
    orientation: PictureOrientation,
    zoom: () -> Zoom,
    grabber: PictureGrabber,
    onPicture: () -> Unit,
    smooth: Boolean,
    modifier: Modifier,
) {
    val firstPicture by rememberUpdatedState(rememberFirstPicture(frames, onPicture))
    if (!Codec.available) {
        LaunchedEffect(Unit) { firstPicture() }
        return UnsupportedPlayback(modifier)
    }
    val picture = remember { LivePicture() }
    val drawn = remember { DrawnSize() }
    val requests = remember { PictureRequests() }
    drawn.Follow(zoom)
    LaunchedEffect(frames) {
        // Only the newest is worth showing; one that's passed over is closed rather than left to the JVM.
        val pictures = Channel<ImageBitmap>(1, BufferOverflow.DROP_OLDEST) { it.asSkiaBitmap().close() }
        launch(Dispatchers.IO) {
            try {
                decodePictures(frames, drawn, requests, pictures)
            } finally {
                pictures.close()
            }
        }
        try {
            for (next in pictures) {
                val old = picture.bitmap
                picture.show(next)
                // Nothing draws it from here on, and what's already drawn keeps the pixels alive by itself.
                old?.asSkiaBitmap()?.close()
                firstPicture()
            }
        } finally {
            // Closes one still waiting to be shown.
            pictures.cancel()
        }
    }
    DisposableEffect(grabber, requests) {
        grabber.grab = { longestSide ->
            // Closed here rather than inside, which a cancelled caller never gets to.
            requests.ask(longestSide)?.use { bitmap -> withContext(Dispatchers.Default) { bitmap.jpeg() } }
        }
        grabber.grabBitmap = { longestSide -> requests.ask(longestSide)?.asComposeImageBitmap() }
        onDispose {
            grabber.grab = null
            grabber.grabBitmap = null
        }
    }
    val showing by remember { derivedStateOf { picture.bitmap != null } }
    Box(modifier.onSizeChanged { drawn.longestSide = maxOf(it.width, it.height) }, contentAlignment = Alignment.Center) {
        if (showing) {
            Image(picture, contentDescription = null, contentScale = ContentScale.Fit, modifier = Modifier.matchParentSize().zoomed(zoom).oriented(orientation))
        }
    }
}

/**
 * Pictures asked of the decoder at a size of their own, since the one on screen is only as big as
 * it's drawn: a snapshot is saved at the size the camera sends.
 */
internal class PictureRequests {
    class Request(val longestSide: Int?) {
        val answer = CompletableDeferred<Bitmap?>()
    }

    val waiting = Channel<Request>(Channel.UNLIMITED)

    /** The newest picture, no longer than [longestSide] if given, for the caller to keep or close; `null` if there's none, or nothing is decoding. */
    suspend fun ask(longestSide: Int?): Bitmap? {
        val request = Request(longestSide)
        waiting.send(request)
        var taken: Bitmap? = null
        try {
            taken = withTimeoutOrNull(TIMEOUT) { request.answer.await() }
            return taken
        } finally {
            if (taken == null) request.giveUp()
        }
    }

    /**
     * Cancelled, so that an answer coming later isn't left for nobody, and one that came just as
     * the wait ended is closed.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun Request.giveUp() {
        answer.cancel()
        if (!answer.isCancelled) answer.getCompleted()?.close()
    }

    private companion object {
        val TIMEOUT = 1.seconds
    }
}

/** The size to copy a picture at, as each pixel here is copied. In steps, so that dragging a window's edge doesn't change it every pixel. */
private fun DrawnSize.fitting(width: Int, height: Int): IntSize =
    IntSize(width, height).fitting(needed.takeUnless { it == 0 }?.let { (it / STEP + 1) * STEP })

/**
 * Decodes [frames], sending the newest picture to [pictures] at the size it's [drawn], and answering
 * [requests] in between, also while no frames come. When catching up from a keyframe, only the last
 * of the burst is worth showing.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
internal suspend fun decodePictures(frames: Flow<VideoFrame>, drawn: DrawnSize, requests: PictureRequests, pictures: SendChannel<ImageBitmap>) = coroutineScope {
    val queue = frames.buffer(BACKLOG).produceIn(this)
    val parameterSets = ParameterSets()
    var decoder: VideoDecoder? = null
    var lastShown = TimeSource.Monotonic.markNow()

    fun decode(frame: VideoFrame) {
        parameterSets.changed(frame)?.let {
            decoder?.close()
            decoder = VideoDecoder.open(frame.codec)
        }
        val current = decoder ?: return // Waiting for a keyframe.
        if (!current.decode(frame)) return
        // A computer that can't keep up still gets to see something.
        if (!queue.isEmpty && lastShown.elapsedNow() < LONGEST_WITHOUT_A_PICTURE) return
        val size = drawn.fitting(current.width, current.height)
        current.picture(size.width, size.height)?.let {
            // Refused only once nobody is showing pictures any more.
            if (pictures.trySend(it.asComposeImageBitmap()).isFailure) it.close()
            lastShown = TimeSource.Monotonic.markNow()
        }
    }

    fun answer(request: PictureRequests.Request) {
        if (!request.answer.isActive) return
        val picture = decoder?.let { current ->
            val size = IntSize(current.width, current.height).fitting(request.longestSide)
            current.picture(size.width, size.height)
        }
        if (!request.answer.complete(picture)) picture?.close()
    }

    try {
        var more = true
        while (more) {
            select {
                requests.waiting.onReceive { answer(it) }
                queue.onReceiveCatching { next ->
                    val frame = next.getOrNull()
                    if (frame != null) {
                        decode(frame)
                    } else {
                        next.exceptionOrNull()?.let { throw it }
                        more = false
                    }
                }
            }
        }
    } finally {
        decoder?.close()
    }
}

private const val BACKLOG = 8
private const val STEP = 128
private val LONGEST_WITHOUT_A_PICTURE = 200.milliseconds
