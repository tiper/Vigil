package io.github.tiper.vigil.ui.feed

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.HtmlElementView
import io.github.tiper.vigil.core.ui.resources.Res
import io.github.tiper.vigil.core.ui.resources.feed_cannot_connect
import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.PictureOrientation
import kotlin.io.encoding.Base64
import kotlin.js.toJsNumber
import kotlinx.browser.document
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import org.w3c.dom.CanvasRenderingContext2D
import org.w3c.dom.HTMLCanvasElement
import org.w3c.dom.HTMLElement
import org.w3c.dom.HTMLVideoElement
import org.w3c.dom.events.Event

/** A playing stream, from `rtsp-player.js`. */
private external interface RtspPlayback : JsAny {
    fun close()
}

/** `rtsp-player.js`, loaded by index.html: plays RTSP through Vigil's relay. */
@JsName("vigilRtsp")
private external object VigilRtsp : JsAny {
    fun available(): Boolean

    fun play(
        video: HTMLVideoElement,
        url: String,
        certificate: String?,
        withAudio: Boolean,
        onAudio: () -> Unit,
        onError: (String, String?) -> Unit,
        onUntrusted: (String) -> Unit,
    ): RtspPlayback
}

/** @param failure which kind it was, when the relay said. */
private data class PlaybackError(val message: String, val failure: FeedFailure?)

/** The relay's `X-Failure`: the names of `RtspException.Reason`. */
private val relayFailures = mapOf(
    "Unreachable" to FeedFailure.Unreachable,
    "Refused" to FeedFailure.Refused,
    "UnknownHost" to FeedFailure.UnknownHost,
    "Unauthorized" to FeedFailure.WrongPassword,
    "Forbidden" to FeedFailure.NotAllowed,
    "Busy" to FeedFailure.Busy,
    "NotFound" to FeedFailure.NotFound,
    "Unsupported" to FeedFailure.Unsupported,
    "Dropped" to FeedFailure.Dropped,
)

private fun playerScriptLoaded(): Boolean = js("typeof vigilRtsp !== 'undefined'")

/**
 * Browsers can't speak RTSP, so this goes through Vigil's relay, given with `?rtspRelay=`, which
 * repackages the stream for a `<video>` element.
 */
@OptIn(ExperimentalComposeUiApi::class) // HtmlElementView
@Composable
internal actual fun PlatformVideoPlayer(
    url: String,
    certificate: String?,
    orientation: PictureOrientation,
    zoom: () -> Zoom,
    sound: PlayerSound?,
    grabber: PictureGrabber,
    onShowing: () -> Unit,
    onUntrusted: (String) -> Unit,
    modifier: Modifier,
) {
    val currentOnShowing by rememberUpdatedState(onShowing)
    val currentOnUntrusted by rememberUpdatedState(onUntrusted)
    if (!playerScriptLoaded() || !VigilRtsp.available()) {
        LaunchedEffect(Unit) { currentOnShowing() }
        return UnsupportedPlayback(modifier)
    }
    var error by remember(url) { mutableStateOf<PlaybackError?>(null) }
    val video = remember(url) {
        (document.createElement("video") as HTMLVideoElement).apply {
            style.position = "relative"
            style.setProperty("object-fit", "contain")
            style.backgroundColor = "black"
        }
    }
    val onAvailable by rememberUpdatedState(sound?.onAvailable)
    val withAudio = sound != null
    DisposableEffect(video, withAudio) {
        val playing: (Event) -> Unit = {
            error = null // Reconnected.
            currentOnShowing()
        }
        video.addEventListener("playing", playing)
        val playback = VigilRtsp.play(
            video,
            url,
            certificate,
            withAudio,
            { onAvailable?.invoke() },
            { message, failure ->
                // The screen says what to do about it; what the relay said is for the log.
                Diagnostics.note("relay", "${failure ?: "failed"}: $message")
                error = PlaybackError(message, relayFailures[failure])
                currentOnShowing()
            },
            {
                currentOnUntrusted(it)
                currentOnShowing()
            },
        )
        onDispose {
            video.removeEventListener("playing", playing)
            playback.close()
        }
    }
    DisposableEffect(video, grabber) {
        grabber.grab = { _ -> video.jpeg() }
        onDispose { grabber.grab = null }
    }
    // Unmuting follows the tap on the sound button, which browsers require before playing sound.
    SideEffect { video.muted = sound?.on != true }
    LaunchedEffect(video) {
        while (!video.isConnected) delay(16)
        video.placeUnderCanvas()
        (video.parentElement as? HTMLElement)?.style?.setProperty("overflow", "hidden")
    }
    val density = LocalDensity.current.density
    var size by remember { mutableStateOf(IntSize.Zero) }
    // Read here, not in the effect, so a new size recomposes and reaches the video.
    val area = size
    // The zoom is followed as it changes, which recomposes nothing.
    LaunchedEffect(video, area, orientation, density, zoom) {
        snapshotFlow { zoom() }.collect { video.fill(area.width / density, area.height / density, orientation, it, density) }
    }
    Box(modifier, contentAlignment = Alignment.Center) {
        HtmlElementView(
            factory = { video },
            // The <video> sits under Compose's canvas (see placeUnderCanvas): clear the canvas over it so it shows through.
            modifier = Modifier
                .matchParentSize()
                .drawBehind { drawRect(Color.Black, blendMode = BlendMode.Clear) }
                .onSizeChanged { size = it },
        )
        error?.let { (message, failure) ->
            // The relay retries by itself, and the screen around this has the way to the camera's settings.
            if (failure != null) FeedProblem(failure, trying = false, onRetry = null, onEdit = null, certificate = null, onTrust = null)
            else FeedMessage(stringResource(Res.string.feed_cannot_connect, message))
        }
    }
}

/** The current picture, or `null` before the first one. */
private fun HTMLVideoElement.jpeg(): ByteArray? {
    if (videoWidth == 0 || videoHeight == 0) return null
    val canvas = document.createElement("canvas") as HTMLCanvasElement
    canvas.width = videoWidth
    canvas.height = videoHeight
    (canvas.getContext("2d") as CanvasRenderingContext2D).drawImage(this, 0.0, 0.0)
    return Base64.decode(canvas.toDataURL("image/jpeg", 0.92.toJsNumber()).substringAfter(','))
}

/**
 * Compose puts interop views in a layer over its canvas, which would hide what Compose draws on
 * the video (the viewer's buttons, stats) and take its taps. Moves that layer under the canvas,
 * whose cleared pixels let the video show through. The layer's parent is Compose's root, in
 * `<body>`; giving the root a stacking context keeps the layer above the page background.
 */
private fun HTMLVideoElement.placeUnderCanvas() {
    var layer: HTMLElement? = this
    while (layer != null && layer.parentElement?.parentElement != document.body) layer = layer.parentElement as? HTMLElement
    val root = layer?.parentElement as? HTMLElement ?: return
    root.style.zIndex = "0"
    layer.style.zIndex = "-1"
}

/** Sizes the video to fill [width] × [height] CSS pixels once turned the way [orientation] says, then zooms it. */
private fun HTMLVideoElement.fill(width: Float, height: Float, orientation: PictureOrientation, zoom: Zoom, density: Float) {
    val (videoWidth, videoHeight) = if (orientation.isSideways) height to width else width to height
    style.width = "${videoWidth}px"
    style.height = "${videoHeight}px"
    style.left = "${(width - videoWidth) / 2}px"
    style.top = "${(height - videoHeight) / 2}px"
    // CSS applies these right to left: turned, mirrored, then zoomed and moved, as Compose's graphics layer does.
    val zoomed = if (zoom.isZoomed) "translate(${zoom.offset.x / density}px, ${zoom.offset.y / density}px) scale(${zoom.scale}) " else ""
    style.transform = zoomed + (if (orientation.mirrored) "scaleX(-1) " else "") + "rotate(${orientation.rotation.degrees}deg)"
}
