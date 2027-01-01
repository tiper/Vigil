package io.github.tiper.vigil.ui.feed

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.PixelCopy
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.viewinterop.AndroidView
import io.github.tiper.vigil.domain.diagnostics.FeedEvent
import io.github.tiper.vigil.domain.diagnostics.FeedJournal
import io.github.tiper.vigil.domain.diagnostics.cause
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.VideoFrame
import io.github.tiper.vigil.video.paddingBelow
import io.github.tiper.vigil.video.pictureSize
import java.io.ByteArrayOutputStream
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ChannelResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.produceIn
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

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
    var texture by remember { mutableStateOf<SurfaceTexture?>(null) }
    var video by remember { mutableStateOf(IntSize(16, 9)) }
    var view by remember { mutableStateOf<TextureView?>(null) }
    val output = remember { DecoderOutput() }
    val currentOnPicture by rememberUpdatedState(rememberFirstPicture(frames, onPicture))
    val currentFrames by rememberUpdatedState(frames)
    Box(modifier.zoomed(zoom).oriented(orientation), contentAlignment = Alignment.Center) {
        // A TextureView, unlike a SurfaceView, clips and layers like any other view in the grid.
        AndroidView(
            factory = { context ->
                TextureView(context).apply {
                    view = this
                    surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                        override fun onSurfaceTextureAvailable(available: SurfaceTexture, width: Int, height: Int) {
                            texture = available
                        }

                        override fun onSurfaceTextureDestroyed(destroyed: SurfaceTexture): Boolean {
                            texture = null
                            return false // Released below, once no decoder is drawing on it.
                        }

                        override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit

                        override fun onSurfaceTextureUpdated(texture: SurfaceTexture) {
                            output.fit(this@apply)
                            currentOnPicture()
                        }
                    }
                }
            },
            modifier = Modifier.aspectRatio(video.width.toFloat() / video.height),
        )
    }
    DisposableEffect(grabber, view) {
        grabber.grab = { longestSide -> view?.jpeg(video.fitting(longestSide), output) }
        grabber.grabBitmap = { longestSide -> view?.bitmap(video.fitting(longestSide), output)?.asImageBitmap() }
        onDispose {
            grabber.grab = null
            grabber.grabBitmap = null
        }
    }
    val target = texture
    LaunchedEffect(target) {
        if (target == null) return@LaunchedEffect
        val surface = Surface(target)
        output.surface = surface
        try {
            snapshotFlow { currentFrames }.collectLatest { latest ->
                output.picture = null
                decode(latest, surface, smooth, onPicture = { output.picture = it }) { width, height -> video = IntSize(width, height) }
            }
        } finally {
            output.surface = null
            output.picture = null
            // A decoder that loses its surface can take the device's other decoders down with it.
            surface.release()
            target.release()
        }
    }
}

/** What the decoder draws on, and where in its pictures the picture is: written as they change, read by grabs. */
private class DecoderOutput {
    @Volatile var surface: Surface? = null
    @Volatile var picture: DecodedPicture? = null

    /** The grab path last taken, so a change of it is logged once. */
    @Volatile var grabbedBy: String? = null

    private var scaleY = 1f

    /**
     * Over padding, draws the picture a little taller from its top, so its last rows — which
     * smoothing tints with the padding's colour — fall outside the view. On the main thread.
     */
    fun fit(view: TextureView) {
        val wanted = picture?.liveScaleY() ?: return
        if (wanted == scaleY) return
        scaleY = wanted
        view.setTransform(if (wanted == 1f) null else Matrix().apply { setScale(1f, wanted) })
    }
}

/**
 * What the view is showing, at [size] rather than the size on screen.
 *
 * Copied from the decoder's last picture, cut to the crop the decoder gave, where it can be. A
 * TextureView's own grab relies on the device to leave out the rows past the crop, and not every
 * device does, even where the view itself shows the picture right: on a Xiaomi 11 Lite NE the
 * Yi Dome's sub stream, coded 640×368 for a 640×360 picture, came back with 8 rows of green padding
 * at the bottom, and the remembered picture shown while a camera loads kept them.
 */
private suspend fun TextureView.bitmap(size: IntSize, output: DecoderOutput): Bitmap? {
    // Parameter sets too broken to read here leave the size to the decoder, which isn't checked when it starts.
    if (!fitsPixelBudget(size.width, size.height)) return null
    val copied = output.copy(size)
    val path = if (copied != null) "PixelCopy" else "getBitmap"
    if (output.grabbedBy != path) {
        output.grabbedBy = path
        Log.d(TAG, "Pictures grabbed by $path, of ${output.picture?.picture()}")
    }
    return copied ?: withContext(Dispatchers.Main) { getBitmap(size.width, size.height) }
}

/** The decoder's last picture, its crop alone, at [size]; null where the device can't copy it. */
private suspend fun DecoderOutput.copy(size: IntSize): Bitmap? {
    // Android 7 can only copy a whole surface, padding and all.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    val surface = surface ?: return null
    val area = picture?.picture() ?: return null
    if (size.width <= 0 || size.height <= 0) return null
    val bitmap = Bitmap.createBitmap(size.width, size.height, Bitmap.Config.ARGB_8888)
    val result = suspendCancellableCoroutine { done ->
        try {
            PixelCopy.request(surface, Rect(area.left, area.top, area.right, area.bottom), bitmap, { done.resume(it) }, copyHandler)
        } catch (e: IllegalArgumentException) {
            // The surface went away meanwhile.
            done.resume(PixelCopy.ERROR_SOURCE_INVALID)
        }
    }
    if (result == PixelCopy.SUCCESS) return bitmap
    bitmap.recycle()
    return null
}

private val copyHandler by lazy { Handler(Looper.getMainLooper()) }

/** [bitmap] as a JPEG. */
private suspend fun TextureView.jpeg(size: IntSize, output: DecoderOutput): ByteArray? {
    val bitmap = bitmap(size, output) ?: return null
    return withContext(Dispatchers.Default) {
        ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 92, it) }.toByteArray().also { bitmap.recycle() }
    }
}

/** Feeds [frames] to a hardware decoder that draws straight onto [surface]. */
@OptIn(ExperimentalCoroutinesApi::class)
private suspend fun decode(
    frames: Flow<VideoFrame>,
    surface: Surface,
    smooth: Boolean,
    onPicture: (DecodedPicture) -> Unit,
    onSize: (Int, Int) -> Unit,
) =
    withContext(Dispatchers.IO) {
        var codec: MediaCodec? = null
        var padded = false
        val parameterSets = ParameterSets()
        val info = MediaCodec.BufferInfo()
        var newestInputUs = 0L
        var newestArrival = TimeSource.Monotonic.markNow()
        var inBurst = false
        var pictured = false

        /** The decoder's stream, for the log: its size and codec. */
        var stream: String? = null

        /**
         * Waits up to [waitUs] for the first picture, so that one doesn't sit there until the next frame comes.
         * Returns whether the decoder gave a picture or a new format.
         */
        fun render(decoder: MediaCodec, waitUs: Long = 0): Boolean {
            var wait = waitUs
            var gave = false
            while (true) {
                val index = decoder.dequeueOutputBuffer(info, wait)
                if (index >= 0 || index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) gave = true
                when {
                    // Live: show each picture now. When catching up from a keyframe, skip the old ones.
                    index >= 0 -> {
                        wait = 0
                        pictured = true
                        decoder.releaseOutputBuffer(index, !inBurst || newestInputUs - info.presentationTimeUs < CATCH_UP_US)
                    }
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> decoder.outputFormat.let { format ->
                        val width = format.cropped(MediaFormat.KEY_WIDTH, "crop-left", "crop-right")
                        val height = format.cropped(MediaFormat.KEY_HEIGHT, "crop-top", "crop-bottom")
                        format.picture()?.copy(paddedBelow = padded)?.let { picture ->
                            Log.d(
                                TAG,
                                "Decoder ${decoder.name} output ${picture.width}x${picture.height}, crop ${picture.cropLeft},${picture.cropTop}-" +
                                    "${picture.cropRight},${picture.cropBottom}, stride ${format.integer("stride")}, slice height ${format.integer("slice-height")}" +
                                    ", padded below $padded",
                            )
                            onPicture(picture)
                        }
                        if (width > 0 && height > 0) onSize(width, height)
                    }
                    else -> return gave
                }
            }
        }

        val choice = FrameChoice(smooth, ::decodeBudgetFor)
        val idle = IdleDrain()
        var failures: DecoderFailures? = null
        try {
            // Each pass collects the frames once; a pass that ends early starts again from the
            // latest keyframe, which the feed gives first while it still keeps the frames since,
            // rather than waiting for the next.
            collecting@ while (true) {
                // Rendezvous, as collecting would be: the feed decides what a slow decoder misses.
                val arriving = frames.buffer(Channel.RENDEZVOUS).produceIn(this)
                // Pictures given to this decoder since its keyframe.
                var given = -1
                try {
                    while (true) {
                        // The type, as the select's timeout is null and the plain wait's never is.
                        val next: ChannelResult<VideoFrame>? = if (idle.looking) {
                            // A select, so that giving up the wait can never lose the frame that just came.
                            select {
                                arriving.onReceiveCatching { it }
                                onTimeout(IDLE_DRAIN) { null }
                            }
                        } else {
                            // Nothing left in the decoder: only a frame can bring more.
                            arriving.receiveCatching()
                        }
                        if (next == null) {
                            // Nothing more is coming for now, as when footage is paused: what's decoded mustn't wait for a frame that isn't coming.
                            idle.drained(found = runCatching { codec?.let { render(it) } == true }.getOrDefault(false))
                            continue
                        }
                        idle.frameCame()
                        next.exceptionOrNull()?.let { throw it }
                        val frame = next.getOrNull() ?: break@collecting
                        when (choice.next(frame)) {
                            FrameChoice.Next.Skip -> continue
                            FrameChoice.Next.StartAgain -> {
                                Log.d(TAG, "Room to decode every frame of a ${stream ?: "new"} stream: starting again from its latest keyframe")
                                continue@collecting
                            }
                            FrameChoice.Next.Decode -> Unit
                        }
                        try {
                            parameterSets.changed(frame)?.let { sets ->
                                codec?.let { FeedJournal.shared.record(FeedEvent.DecoderReleased(it.name, pictured)); it.release() }
                                codec = null
                                val (width, height) = pictureSize(frame.codec, sets[sets.size - 2])
                                // Refused before a decoder is set up: one that fails to start for it would
                                // also leave every camera without low-latency decoding. No decoder means
                                // waiting, without retries, until a keyframe brings other parameter sets.
                                val (claimedWidth, claimedHeight) = frame.biggestPicture()
                                if (!fitsPixelBudget(claimedWidth, claimedHeight)) {
                                    Log.w(TAG, "Refusing a ${claimedWidth}x$claimedHeight ${frame.codec} stream: over 8K")
                                    choice.stopped()
                                    return@let
                                }
                                padded = runCatching { paddingBelow(frame.codec, sets[sets.size - 2]) > 0 }.getOrDefault(false)
                                // Broken parameter sets give no size: the decoder may still find it, once it's running.
                                if (width > 0 && height > 0) onSize(width, height)
                                val mime = if (frame.codec == VideoCodec.H265) MediaFormat.MIMETYPE_VIDEO_HEVC else MediaFormat.MIMETYPE_VIDEO_AVC
                                val started = (width.takeIf { it > 0 } ?: 1920) to (height.takeIf { it > 0 } ?: 1080)
                                stream = "${started.first}x${started.second} ${frame.codec}"
                                codec = startDecoder(mime, started.first, started.second, surface)
                                    .also { pictured = false; FeedJournal.shared.record(FeedEvent.DecoderStarted(it.name, width, height)) }
                                choice.started(started.first, started.second)
                            }
                            val decoder = codec ?: continue // Waiting for a keyframe.
                            if (frame.isKeyframe) given = 0 else given++
                            var input: Int
                            while (true) {
                                input = decoder.dequeueInputBuffer(10_000)
                                if (input >= 0) break
                                render(decoder)
                                ensureActive()
                            }
                            val buffer = decoder.getInputBuffer(input)!!.apply { clear() }
                            frame.writeAnnexB(buffer::put)
                            val flags = if (frame.isKeyframe) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0
                            newestInputUs = frame.timestamp * 1000 / 90
                            inBurst = newestArrival.elapsedNow() < BURST_GAP
                            newestArrival = TimeSource.Monotonic.markNow()
                            decoder.queueInputBuffer(input, 0, buffer.position(), newestInputUs, flags)
                            render(decoder, if (inBurst) 0 else PICTURE_WAIT_US)
                            failures?.decoded(at = given)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            // No decoder free, or a picture the decoder couldn't handle: a new
                            // decoder, from the latest keyframe. One that was decoding every
                            // frame of a grid tile by choice goes back to keyframes.
                            FeedJournal.shared.record(FeedEvent.DecoderFailed(codec?.name ?: "starting", cause(e)))
                            codec?.release()
                            codec = null
                            parameterSets.reset()
                            choice.failed()
                            val wait = (failures ?: DecoderFailures("a ${stream ?: "new"} stream").also { failures = it }).failed(e, at = given)
                            Log.w(TAG, "Decoder failed on a ${stream ?: "new"} stream; starting again from its latest keyframe in $wait", e)
                            delay(wait)
                            continue@collecting
                        }
                    }
                } finally {
                    arriving.cancel()
                }
            }
        } finally {
            codec?.let { FeedJournal.shared.record(FeedEvent.DecoderReleased(it.name, pictured)); it.release() }
            choice.close()
        }
    }

/** What every view decoding every picture shares; `null` where the device doesn't say what its decoder manages. */
private val decodeBudget: DecodeBudget? by lazy {
    runCatching { decodeCapacity() }
        .onFailure { Log.w(TAG, "No word on what this device's decoder manages: grid tiles on streams bigger than 960x540 show keyframes", it) }
        .getOrNull()
        ?.let { capacity ->
            Log.d(TAG, "This device's H.264 decoder gets through $capacity blocks a second")
            DecodeBudget(capacity)
        }
}

/**
 * The budget a stream in [codec] shares. H.265 shares H.264's chip where it has hardware of its
 * own; decoded in software instead, every frame of it costs far more than the budget would know.
 */
private fun decodeBudgetFor(codec: VideoCodec): DecodeBudget? =
    if (codec == VideoCodec.H264 || hevcInHardware) decodeBudget else null

private val hevcInHardware: Boolean by lazy {
    runCatching {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            !info.isEncoder && info.isHardware && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_HEVC, ignoreCase = true) }
        }
    }.getOrDefault(false)
}

/**
 * What the device's best H.264 decoder says it gets through, in 16×16 blocks a second, taken at
 * the largest common size it plays: its own hardware, where there is one, as a software decoder is
 * a last resort that would only crowd out the rest. What the maker measured, where they say, as
 * what a decoder supports is often its standard's ceiling rather than what the chip keeps up.
 */
private fun decodeCapacity(): Long? {
    val decoders = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { info ->
        !info.isEncoder && info.supportedTypes.any { it.equals(MediaFormat.MIMETYPE_VIDEO_AVC, ignoreCase = true) }
    }
    val hardware = decoders.filter { it.isHardware }
    return (hardware.ifEmpty { decoders }).maxOfOrNull { info ->
        val video = info.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities ?: return@maxOfOrNull 0L
        val (width, height) = SIZES.firstOrNull { (width, height) -> video.isSizeSupported(width, height) } ?: return@maxOfOrNull 0L
        val fps = video.getAchievableFrameRatesFor(width, height)?.upper ?: video.getSupportedFrameRatesFor(width, height).upper
        (fps * ((width + 15) / 16) * ((height + 15) / 16)).toLong()
    }?.takeIf { it > 0 }
}

/** Whether the chip does the work; before Android 10 only Android's own software codecs are known not to, by name. */
val MediaCodecInfo.isHardware: Boolean
    get() = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        isHardwareAccelerated
    } else {
        !name.startsWith("OMX.google.", ignoreCase = true) && !name.startsWith("c2.android.", ignoreCase = true)
    }

/** Sizes to ask a decoder's rate at, largest first. */
private val SIZES = listOf(1920 to 1080, 1280 to 720, 640 to 480)

/**
 * Pictures are asked for as soon as they're decoded, where the decoder says it can. Some say so
 * and then refuse to start at all rather than simply taking their time: the Redmi 7A's is one, and
 * every stream on it was sound and figures over a black picture. A picture late beats no picture,
 * so it's asked again the ordinary way — with a new decoder, as a refused one is spent — and the
 * refusal is remembered, so that no later picture is paid for with a failed start.
 */
private fun startDecoder(mime: String, width: Int, height: Int, surface: Surface): MediaCodec {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && mime !in slowToStart) {
        try {
            return started(mime, width, height, surface, lowLatency = true)
        } catch (e: RuntimeException) {
            Log.w(TAG, "This decoder won't show $mime pictures as soon as they're ready; asking it the ordinary way", e)
            slowToStart += mime
        }
    }
    return started(mime, width, height, surface, lowLatency = false)
}

/** A running decoder, or released again if it can't start: the device has only so many of them. */
private fun started(mime: String, width: Int, height: Int, surface: Surface, lowLatency: Boolean): MediaCodec =
    MediaCodec.createDecoderByType(mime).also { decoder ->
        try {
            val format = MediaFormat.createVideoFormat(mime, width, height)
            if (lowLatency) format.setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            decoder.configure(format, surface, null, 0)
            decoder.start()
        } catch (e: RuntimeException) {
            decoder.release()
            throw e
        }
    }


/** Decoders that say they'll hand pictures over as soon as they're decoded, and then won't start if asked to. */
private val slowToStart = ConcurrentHashMap.newKeySet<String>()

private const val TAG = "VigilVideo"

/** How far behind the newest frame a decoded picture may be and still be shown. */
private const val CATCH_UP_US = 250_000L

/** Frames closer together than this are a replay being caught up on: nothing films that fast for long enough to matter. */
private val BURST_GAP = 100.milliseconds

/** How long without a frame before looking for pictures the decoder still holds. */
private val IDLE_DRAIN = 50.milliseconds

/** A hardware decoder's usual time for a picture. */
private const val PICTURE_WAIT_US = 16_000L

/** The output's buffer and the crop in it, or none if the decoder doesn't say its size. */
private fun MediaFormat.picture(): DecodedPicture? {
    val width = integer(MediaFormat.KEY_WIDTH) ?: return null
    val height = integer(MediaFormat.KEY_HEIGHT) ?: return null
    return DecodedPicture(
        width = width,
        height = height,
        cropLeft = integer("crop-left") ?: 0,
        cropTop = integer("crop-top") ?: 0,
        cropRight = integer("crop-right") ?: (width - 1),
        cropBottom = integer("crop-bottom") ?: (height - 1),
    )
}

private fun MediaFormat.integer(key: String): Int? = if (containsKey(key)) getInteger(key) else null

private fun MediaFormat.cropped(key: String, start: String, end: String): Int =
    if (containsKey(start) && containsKey(end)) getInteger(end) - getInteger(start) + 1 else getInteger(key)
