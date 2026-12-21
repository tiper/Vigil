package io.github.tiper.vigil.ui.feed

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.tiper.vigil.core.ui.resources.Res
import io.github.tiper.vigil.core.ui.resources.feed_last_picture
import io.github.tiper.vigil.core.ui.resources.feed_reconnecting
import io.github.tiper.vigil.core.ui.resources.feed_stalled
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.ui.theme.VigilColors
import io.github.tiper.vigil.ui.time.formatClockTime
import io.github.tiper.vigil.ui.time.uses24HourClock
import io.github.tiper.vigil.ui.window.LocalPictureInPicture
import io.github.tiper.vigil.ui.window.LocalWindowLifecycle
import io.github.tiper.vigil.ui.window.seen
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.scan
import org.jetbrains.compose.resources.stringResource

/** How a camera's picture is doing, for screens that show it beside the picture. */
enum class FeedStatus {
    Connecting,
    Live,

    /** Still connected, but the picture has stopped moving. */
    Stalled,
    Reconnecting,
    Failed,
}

/**
 * Renders a live camera feed: JPEG frames, H.264 frames, or a platform video player for RTSP.
 * Feeds only run while Vigil is on screen, picture-in-picture included. When a camera drops out, its last picture stays up,
 * labelled, so it can't be mistaken for live. One that hasn't shown a picture yet says why, in words.
 *
 * @param zoom read only as the picture is drawn, so that a pinch doesn't recompose this.
 * @param onRetry adds a button to try a failed camera again right away.
 * @param onEdit adds a button to the camera's settings to a failed camera.
 * @param onTrust adds a way to accept the certificate of a camera that's refused for it.
 * @param onStatus told whenever the status changes; `null` where a platform player hides it.
 * @param grabber for reading the picture back from a video this is showing.
 * @param pictureKey the camera, if it should start from its recent picture, as remembered under this key, rather than from black.
 */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTime::class)
@Composable
fun CameraFeedView(
    feed: Flow<CameraFeed>,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    orientation: PictureOrientation = PictureOrientation(),
    zoom: () -> Zoom = NoZoom,
    playerSound: PlayerSound? = null,
    onRetry: (() -> Unit)? = null,
    onEdit: (() -> Unit)? = null,
    onTrust: ((String) -> Unit)? = null,
    onStatus: ((FeedStatus?) -> Unit)? = null,
    grabber: PictureGrabber? = null,
    pictureKey: String? = null,
    /** Whether every picture is shown, or on Android those of a big stream only while the decoder has room, and a keyframe now and then otherwise: all a weak device can spare for a grid. */
    smooth: Boolean = true,
    /** Told what keeps the camera from showing anything, or `null`, for a screen that says so itself: then a sign is all that's shown here. */
    onFailure: ((FeedFailure?) -> Unit)? = null,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val pictureInPicture = LocalPictureInPicture.current
    val window = LocalWindowLifecycle.current ?: lifecycle
    // Video runs at dozens of frames a second per camera, none of which need the main thread.
    val visibleFeed = remember(feed, lifecycle, pictureInPicture) {
        lifecycle.seen(pictureInPicture)
            .flatMapLatest { visible -> if (visible) feed else emptyFlow() }
            .flowOn(Dispatchers.Default)
            .buffer(Channel.RENDEZVOUS)
    }
    // What decodes, plays or looks at the picture goes when nobody can see it, and gives its decoder back.
    // A screen being left isn't that: its last picture stays up while it fades out.
    val onScreen by remember(window, pictureInPicture) { window.seen(pictureInPicture) }.collectAsState(true)
    val drawn = remember { DrawnSize() }
    val picture = remember { LivePicture(FrameRing()) }
    // Nobody saves this one, and the latest keyframe does for a picture that's on screen for a moment.
    val pictureSource = grabber ?: remember { PictureGrabber(keyframesAreEnough = true) }
    // The feed's own: a camera changed from pictures to video mustn't have an old picture remembered as its newest.
    val recent = remember(visibleFeed) { RecentJpeg() }
    // The decoder takes its frames from the collection below: subscribing to the feed again would keep a second backlog of it.
    val video = remember(visibleFeed) { VideoTee() }
    drawn.Follow(zoom)
    val state by produceState(FeedUiState(), visibleFeed) {
        var lastPicture: Instant? = null
        visibleFeed
            // The decoder gets the frames from here; for the rest, only that they're coming matters.
            .onEach {
                if (it is CameraFeed.Video) {
                    lastPicture = Clock.System.now()
                    video.send(it.frame)
                }
            }
            .distinctUntilChanged { old, new -> old is CameraFeed.Video && new is CameraFeed.Video }
            .scan(FeedUiState()) { state, item ->
                when (item) {
                    CameraFeed.Connecting -> state.copy(connecting = true)
                    CameraFeed.Stalled -> state.copy(stalled = true, lastPicture = lastPicture)
                    // No old picture for a camera that's refused: what to do about it needs the room.
                    is CameraFeed.Failed -> (if (item.certificate != null) FeedUiState() else state)
                        .copy(connecting = false, failure = item.failure, certificate = item.certificate, network = item.network, lastPicture = lastPicture)
                    is CameraFeed.PlatformPlayback -> FeedUiState(FeedContent.Playback(item.url, item.certificate))
                    is CameraFeed.Video -> FeedUiState(FeedContent.Video, lastPicture = state.lastPicture)
                    // A corrupt frame keeps the previous picture on screen.
                    is CameraFeed.Frame -> runCatching { decodeFrame(item.jpeg, drawn.needed, picture.ring) }.getOrNull()
                        ?.let {
                            lastPicture = Clock.System.now()
                            recent.jpeg = item.jpeg
                            FeedUiState(FeedContent.Picture(it), lastPicture = state.lastPicture)
                        } ?: state
                }
            }
            .distinctUntilChanged()
            .flowOn(Dispatchers.Default)
            // Only the newest picture is worth showing; older ones are megabytes each.
            .conflate()
            .collect { next ->
                // Each new picture only needs drawing: recomposing a wall of cameras for it would cost dozens of passes a second.
                val content = next.content
                value = if (content is FeedContent.Picture) next.copy(content = FeedContent.Live).also { picture.show(content.bitmap) } else next
            }
    }

    val currentOnStatus by rememberUpdatedState(onStatus)
    val status = state.status
    LaunchedEffect(status) { currentOnStatus?.invoke(status) }

    val currentOnFailure by rememberUpdatedState(onFailure)
    LaunchedEffect(state.failure, state.content == null) { currentOnFailure?.invoke(state.failure.takeIf { state.content == null }) }

    if (pictureKey != null && onScreen) RememberPicture(pictureKey, pictureSource, recent, drawn)

    val failure = state.failure
    val held = remember(pictureKey, onScreen) { pictureKey?.let { PictureMemory[it] } }
    var showing by remember(visibleFeed, onScreen) { mutableStateOf(false) }
    Box(
        modifier.background(Color.Black).clipToBounds().onSizeChanged { drawn.longestSide = maxOf(it.width, it.height) },
        contentAlignment = Alignment.Center,
    ) {
        when (val content = state.content) {
            null -> if (failure != null) FeedProblem(failure, trying = state.connecting, onRetry, onEdit, state.certificate, onTrust, state.network, brief = onFailure != null)
            is FeedContent.Picture, FeedContent.Live -> Image(
                painter = picture,
                contentDescription = contentDescription,
                contentScale = contentScale,
                modifier = Modifier.fillMaxSize().zoomed(zoom).oriented(orientation),
            )
            is FeedContent.Playback -> if (onScreen) {
                var refused by remember(content) { mutableStateOf<String?>(null) }
                val shown = refused
                if (shown != null) {
                    val failure = if (content.certificate == null) FeedFailure.NewCertificate else FeedFailure.ChangedCertificate
                    FeedProblem(failure, trying = false, onRetry = null, onEdit, shown, onTrust)
                } else PlatformVideoPlayer(content.url, content.certificate, orientation, zoom, playerSound?.silentWhileCovered(), pictureSource, onShowing = { showing = true }, onUntrusted = { refused = it }, Modifier.fillMaxSize())
            }
            FeedContent.Video -> if (onScreen) {
                VideoFrameView(
                    video.frames,
                    orientation,
                    zoom,
                    pictureSource,
                    onPicture = { showing = true },
                    smooth = smooth,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        val waiting = when (state.content) {
            null -> failure == null
            FeedContent.Video, is FeedContent.Playback -> !showing
            else -> false
        }
        PictureArrives(!waiting, held, orientation, zoom, Modifier.matchParentSize())
        // One or the other: a held picture mustn't pass for live, so that's what gets said.
        when {
            status == FeedStatus.Reconnecting -> HeldPicture(state.lastPicture, trying = true)
            status == FeedStatus.Stalled -> HeldPicture(state.lastPicture, trying = false)
            waiting -> Connecting()
        }
    }
}

/** Cameras usually answer at once, and a spinner that flashes by only makes that look like a stall. */
@Composable
internal fun Connecting() {
    val waited by produceState(false) {
        delay(SPINNER_DELAY)
        value = true
    }
    if (waited) CircularProgressIndicator(color = Color.White.copy(alpha = 0.8f))
}

/**
 * Covers the picture until it starts, with [held] where there is one. Black lifts away rather than
 * have the picture pop in; [held] goes at once, being the same picture, as fading it would dim both.
 * On top of the video, since iOS native views ignore a graphics layer's alpha.
 */
@Composable
private fun PictureArrives(showing: Boolean, held: ImageBitmap?, orientation: PictureOrientation, zoom: () -> Zoom, modifier: Modifier = Modifier) {
    // On iOS the video of the screen being left is still there underneath, until the change of screens ends.
    val settled by produceState(held == null) {
        delay(SCREEN_CHANGE)
        value = true
    }
    val cover by animateFloatAsState(if (showing && settled) 0f else 1f, if (held == null) tween(PICTURE_FADE_MS) else snap())
    if (cover > 0f) {
        Box(modifier.drawBehind { drawRect(Color.Black, alpha = cover) }) {
            if (held != null) Image(held, contentDescription = null, Modifier.fillMaxSize().zoomed(zoom).oriented(orientation), alpha = cover)
        }
    }
}

/**
 * Says that a picture has stopped, leaving it as it was: reconnecting, with a spinner, while
 * [trying] to get it back, else stalled, with a warning sign. Small tiles get just the sign.
 */
@OptIn(ExperimentalTime::class)
@Composable
private fun HeldPicture(lastPicture: Instant?, trying: Boolean) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val roomy = maxWidth >= ROOMY_WIDTH
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .background(VigilColors.Scrim, RoundedCornerShape(12.dp))
                .padding(horizontal = if (roomy) 16.dp else 8.dp, vertical = 8.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (trying) {
                    CircularProgressIndicator(Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
                }
                if (roomy) Text(stringResource(if (trying) Res.string.feed_reconnecting else Res.string.feed_stalled), color = Color.White, style = MaterialTheme.typography.labelLarge)
            }
            if (roomy && lastPicture != null) {
                Text(
                    stringResource(Res.string.feed_last_picture, formatClockTime(lastPicture, uses24HourClock())),
                    color = Color.White.copy(alpha = 0.8f),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
}

/** What's on screen, and whether the camera is (re)connecting or failed while it stays up. */
@OptIn(ExperimentalTime::class)
internal data class FeedUiState(
    val content: FeedContent? = null,
    val connecting: Boolean = content == null,
    val failure: FeedFailure? = null,
    /** What the camera showed, when it's that which [failure] is about. */
    val certificate: String? = null,
    /** The camera's network, when [failure] may be for this device not being on it. */
    val network: String? = null,
    val lastPicture: Instant? = null,
    /** Whether pictures have stopped coming on a connection that's still open. */
    val stalled: Boolean = false,
) {
    val status: FeedStatus?
        get() = when {
            content is FeedContent.Playback -> null
            content == null -> if (failure != null) FeedStatus.Failed else FeedStatus.Connecting
            failure != null -> FeedStatus.Reconnecting
            stalled -> FeedStatus.Stalled
            connecting -> FeedStatus.Connecting
            else -> FeedStatus.Live
        }
}

internal sealed interface FeedContent {
    /** Pictures have started: [LivePicture] holds the newest. */
    data object Live : FeedContent

    class Picture(val bitmap: ImageBitmap) : FeedContent
    data class Playback(val url: String, val certificate: String?) : FeedContent
    data object Video : FeedContent
}

internal val SPINNER_DELAY = 500.milliseconds
private val SCREEN_CHANGE = 350.milliseconds
private const val PICTURE_FADE_MS = 200
