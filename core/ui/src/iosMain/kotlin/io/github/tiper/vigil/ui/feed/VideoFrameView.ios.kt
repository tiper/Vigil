package io.github.tiper.vigil.ui.feed

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.UIKitInteropProperties
import androidx.compose.ui.viewinterop.UIKitView
import io.github.tiper.vigil.domain.model.LumaFrame
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.service.KeyframeDecoder
import io.github.tiper.vigil.ui.window.LayerPictureInPicture
import io.github.tiper.vigil.ui.window.LocalPictureInPicture
import io.github.tiper.vigil.video.VideoCodec
import io.github.tiper.vigil.video.VideoFrame
import kotlin.math.PI
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlinx.cinterop.CPointerVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.alloc
import kotlinx.cinterop.allocArray
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.readBytes
import kotlinx.cinterop.readValue
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.set
import kotlinx.cinterop.useContents
import kotlinx.cinterop.usePinned
import kotlinx.cinterop.value
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import platform.AVFoundation.AVLayerVideoGravityResizeAspect
import platform.AVFoundation.AVQueuedSampleBufferRenderingStatusFailed
import platform.AVFoundation.AVSampleBufferDisplayLayer
import platform.AVFoundation.enqueueSampleBuffer
import platform.AVFoundation.flush
import platform.AVFoundation.status
import platform.CoreFoundation.CFArrayGetValueAtIndex
import platform.CoreFoundation.CFDictionarySetValue
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFRetain
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreGraphics.CGAffineTransformConcat
import platform.CoreGraphics.CGAffineTransformIdentity
import platform.CoreGraphics.CGAffineTransformMakeRotation
import platform.CoreGraphics.CGAffineTransformMakeScale
import platform.CoreGraphics.CGAffineTransformMakeTranslation
import platform.CoreGraphics.CGImageRelease
import platform.CoreGraphics.CGPointMake
import platform.CoreGraphics.CGRectMake
import platform.CoreImage.CIContext
import platform.CoreImage.CIImage
import platform.CoreImage.createCGImage
import platform.CoreMedia.CMBlockBufferCreateWithMemoryBlock
import platform.CoreMedia.CMBlockBufferGetDataLength
import platform.CoreMedia.CMBlockBufferRef
import platform.CoreMedia.CMBlockBufferRefVar
import platform.CoreMedia.CMBlockBufferReplaceDataBytes
import platform.CoreMedia.CMFormatDescriptionRef
import platform.CoreMedia.CMFormatDescriptionRefVar
import platform.CoreMedia.CMSampleBufferCreateReady
import platform.CoreMedia.CMSampleBufferGetSampleAttachmentsArray
import platform.CoreMedia.CMSampleBufferRef
import platform.CoreMedia.CMSampleBufferRefVar
import platform.CoreMedia.CMVideoFormatDescriptionCreateFromH264ParameterSets
import platform.CoreMedia.CMVideoFormatDescriptionCreateFromHEVCParameterSets
import platform.CoreMedia.kCMBlockBufferAssureMemoryNowFlag
import platform.CoreMedia.kCMSampleAttachmentKey_DisplayImmediately
import platform.CoreVideo.CVImageBufferRef
import platform.CoreVideo.CVPixelBufferGetBaseAddressOfPlane
import platform.CoreVideo.CVPixelBufferGetBytesPerRowOfPlane
import platform.CoreVideo.CVPixelBufferGetHeightOfPlane
import platform.CoreVideo.CVPixelBufferGetPixelFormatType
import platform.CoreVideo.CVPixelBufferGetWidthOfPlane
import platform.CoreVideo.CVPixelBufferLockBaseAddress
import platform.CoreVideo.CVPixelBufferUnlockBaseAddress
import platform.CoreVideo.kCVPixelBufferLock_ReadOnly
import platform.CoreVideo.kCVPixelFormatType_420YpCbCr8BiPlanarFullRange
import platform.CoreVideo.kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange
import platform.CoreVideo.kCVPixelFormatType_420YpCbCr8Planar
import platform.CoreVideo.kCVPixelFormatType_420YpCbCr8PlanarFullRange
import platform.Foundation.NSData
import platform.QuartzCore.CATransaction
import platform.UIKit.UIColor
import platform.UIKit.UIImage
import platform.UIKit.UIImageJPEGRepresentation
import platform.UIKit.UIView
import platform.VideoToolbox.VTDecompressionSessionCreate
import platform.VideoToolbox.VTDecompressionSessionDecodeFrameWithOutputHandler
import platform.VideoToolbox.VTDecompressionSessionInvalidate
import platform.VideoToolbox.VTDecompressionSessionRefVar
import platform.posix.memcpy
import platform.posix.size_tVar
import platform.posix.uint8_tVar

@OptIn(ExperimentalForeignApi::class)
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
    val view = remember { VideoDisplayView() }
    val currentOnPicture by rememberUpdatedState(rememberFirstPicture(frames, onPicture))
    val density = LocalDensity.current.density
    UIKitView(
        factory = { view },
        modifier = modifier,
        // Only a picture: taps, pinches and swipes belong to the screen around it.
        properties = UIKitInteropProperties(interactionMode = null),
        // Reading the zoom here updates the view as it changes, without recomposing.
        update = {
            it.orientation = orientation
            it.zoom = zoom()
            it.density = density
        },
    )
    val pictureInPicture = LocalPictureInPicture.current as? LayerPictureInPicture
    DisposableEffect(view, pictureInPicture) {
        pictureInPicture?.attach(view.displayLayer)
        onDispose { pictureInPicture?.detach(view.displayLayer) }
    }
    val pictureRequests = remember { Channel<PictureRequest<*>>(Channel.CONFLATED) }
    DisposableEffect(grabber) {
        suspend fun <T> ask(request: PictureRequest<T>): T? {
            pictureRequests.send(request)
            // The stream may have stopped, and the next frame with it.
            return withTimeoutOrNull(PICTURE_TIMEOUT) { request.answer.await() }
        }
        // A smaller picture is only ever one to start the next screen from: the keyframe does for that.
        grabber.grab = { longestSide -> ask(PictureRequest(keyframeOnly = longestSide != null) { it.jpeg() }) }
        grabber.grabBitmap = { longestSide -> ask(PictureRequest(keyframeOnly = true) { it.bitmap(longestSide) }) }
        onDispose {
            grabber.grab = null
            grabber.grabBitmap = null
        }
    }
    LaunchedEffect(view, frames) {
        // The layer takes samples from any thread, and each is a whole frame copied more than once.
        withContext(Dispatchers.Default) {
            var format: VideoFormat? = null
            val parameterSets = ParameterSets()
            // The layer never gives its pictures back, so the last one is decoded again when asked for.
            val sinceKeyframe = ArrayList<VideoFrame>()
            var checking: Job? = null
            try {
                frames.collect { frame ->
                    parameterSets.changed(frame)?.let { sets ->
                        format?.release()
                        format = VideoFormat.create(frame.codec, sets)
                        view.displayLayer.flush()
                    }
                    val current = format ?: return@collect // Waiting for a keyframe.
                    if (view.displayLayer.status == AVQueuedSampleBufferRenderingStatusFailed) {
                        // The decoder gave up (e.g. after the app was in the background): restart at a keyframe.
                        view.displayLayer.flush()
                        if (!frame.isKeyframe) return@collect
                    }
                    view.enqueue(frame, current)
                    // Enqueued isn't shown: the layer takes a moment to get its first picture out.
                    if (view.displayLayer.isReadyForDisplay()) {
                        currentOnPicture()
                    } else if (checking?.isActive != true) {
                        // No next frame may come to look again by, as when footage is paused.
                        checking = launch {
                            repeat(READY_CHECKS) {
                                delay(READY_CHECK)
                                if (view.displayLayer.isReadyForDisplay()) return@launch currentOnPicture()
                            }
                        }
                    }
                    // Only to read the picture back: on a wall every frame would be a minute of video per tile.
                    if (frame.isKeyframe) sinceKeyframe.clear()
                    if (sinceKeyframe.size < MAX_FRAMES_KEPT && (frame.isKeyframe || !grabber.keyframesAreEnough)) sinceKeyframe += frame
                    pictureRequests.tryReceive().getOrNull()?.let { request ->
                        val pictures = if (request.keyframeOnly) sinceKeyframe.take(1) else sinceKeyframe.toList()
                        val heldFormat = current.retained()
                        // Atomic, so that it starts even if the view goes first, to release the format.
                        launch(start = CoroutineStart.ATOMIC) {
                            try {
                                request.answerFrom(pictures, heldFormat)
                            } finally {
                                heldFormat.release()
                            }
                        }
                    }
                }
            } finally {
                format?.release()
            }
        }
    }
}

/**
 * A wish for the picture on screen, in whatever form [read] makes of it; [keyframeOnly] when the
 * last keyframe is near enough, which decodes in one go.
 */
@OptIn(ExperimentalForeignApi::class)
private class PictureRequest<T>(val keyframeOnly: Boolean, private val read: (CVImageBufferRef) -> T?) {
    val answer = CompletableDeferred<T?>()

    /** Answers with the last of [frames], which start at a keyframe. */
    fun answerFrom(frames: List<VideoFrame>, format: VideoFormat) {
        answer.complete(
            lastPicture(frames, format)?.let { image ->
                try {
                    read(image)
                } finally {
                    CFRelease(image)
                }
            },
        )
    }
}

/** A view whose picture is an [AVSampleBufferDisplayLayer], which decodes H.264 and H.265 in hardware. */
@OptIn(ExperimentalForeignApi::class)
private class VideoDisplayView : UIView(frame = CGRectMake(0.0, 0.0, 0.0, 0.0)) {
    val displayLayer = AVSampleBufferDisplayLayer().apply {
        videoGravity = AVLayerVideoGravityResizeAspect
    }

    init {
        backgroundColor = UIColor.blackColor
        layer.addSublayer(displayLayer)
    }

    var orientation = PictureOrientation()
        set(value) {
            field = value
            setNeedsLayout()
        }

    var zoom = Zoom.None
        set(value) {
            field = value
            setNeedsLayout()
        }

    /** Compose's pixels per UIKit point, to move the zoomed picture as far as Compose says. */
    var density = 1f

    override fun layoutSubviews() {
        super.layoutSubviews()
        val (width, height) = bounds.useContents { size.width to size.height }
        // Turned about its centre, a sideways layer with width and height swapped fills the view.
        var transform = CGAffineTransformMakeRotation(orientation.rotation.degrees * PI / 180)
        if (orientation.mirrored) transform = CGAffineTransformConcat(transform, CGAffineTransformMakeScale(-1.0, 1.0))
        if (zoom.isZoomed) {
            transform = CGAffineTransformConcat(transform, CGAffineTransformMakeScale(zoom.scale.toDouble(), zoom.scale.toDouble()))
            transform = CGAffineTransformConcat(
                transform,
                CGAffineTransformMakeTranslation(zoom.offset.x.toDouble() / density, zoom.offset.y.toDouble() / density),
            )
        }
        CATransaction.begin()
        CATransaction.setDisableActions(true)
        displayLayer.setAffineTransform(CGAffineTransformIdentity.readValue())
        displayLayer.bounds = if (orientation.isSideways) CGRectMake(0.0, 0.0, height, width) else CGRectMake(0.0, 0.0, width, height)
        displayLayer.position = CGPointMake(width / 2, height / 2)
        displayLayer.setAffineTransform(transform)
        CATransaction.commit()
    }

    fun enqueue(frame: VideoFrame, format: VideoFormat) {
        val sample = sampleBuffer(frame, format) ?: return
        try {
            // Live video: show each picture as soon as it's decoded, ignoring timestamps.
            val attachments = CMSampleBufferGetSampleAttachmentsArray(sample, true)
            val first: CFMutableDictionaryRef? = CFArrayGetValueAtIndex(attachments, 0)?.reinterpret()
            CFDictionarySetValue(first, kCMSampleAttachmentKey_DisplayImmediately, kCFBooleanTrue)
            displayLayer.enqueueSampleBuffer(sample)
        } finally {
            CFRelease(sample)
        }
    }
}

/** One picture as a sample of [format], each NAL unit after its 4-byte length; the caller releases it. */
@OptIn(ExperimentalForeignApi::class)
internal fun sampleBuffer(frame: VideoFrame, format: VideoFormat): CMSampleBufferRef? = memScoped {
    val block = blockBuffer(frame) ?: return null
    try {
        val sample = alloc<CMSampleBufferRefVar>()
        val sizes = alloc<size_tVar>().apply { value = CMBlockBufferGetDataLength(block) }
        if (CMSampleBufferCreateReady(null, block, format.description, 1, 0, null, 1, sizes.ptr, sample.ptr) != 0) null else sample.value
    } finally {
        CFRelease(block)
    }
}

/** What [VideoFrame.writeLengthPrefixed] writes, straight into a new block buffer; `null` if empty. The caller releases it. */
@OptIn(ExperimentalForeignApi::class)
internal fun blockBuffer(frame: VideoFrame): CMBlockBufferRef? = memScoped {
    val size = frame.lengthPrefixedSize.toULong()
    if (size == 0uL) return null
    val block = alloc<CMBlockBufferRefVar>()
    if (CMBlockBufferCreateWithMemoryBlock(null, null, size, null, null, 0u, size, kCMBlockBufferAssureMemoryNowFlag, block.ptr) != 0) {
        return null
    }
    var at = 0uL
    frame.writeLengthPrefixed { bytes ->
        bytes.usePinned { CMBlockBufferReplaceDataBytes(it.addressOf(0), block.value, at, bytes.size.toULong()) }
        at += bytes.size.toULong()
    }
    block.value
}

/** Slow to make, and fine to share. */
private val ciContext by lazy { CIContext() }

/** The last of [frames], which start at a keyframe, decoded; the caller releases it. */
@OptIn(ExperimentalForeignApi::class)
private fun lastPicture(frames: List<VideoFrame>, format: VideoFormat): CVImageBufferRef? = memScoped {
    val session = alloc<VTDecompressionSessionRefVar>()
    if (VTDecompressionSessionCreate(null, format.description, null, null, null, session.ptr) != 0) return null
    var last: CVImageBufferRef? = null
    try {
        for (frame in frames) {
            val sample = sampleBuffer(frame, format) ?: continue
            // Without the asynchronous flag, the handler runs before the call returns.
            VTDecompressionSessionDecodeFrameWithOutputHandler(session.value, sample, 0u, null) { status, _, image, _, _ ->
                if (status == 0 && image != null) {
                    last?.let(::CFRelease)
                    last = CFRetain(image)?.reinterpret()
                }
            }
            CFRelease(sample)
        }
        last.also { last = null }
    } finally {
        last?.let(::CFRelease)
        VTDecompressionSessionInvalidate(session.value)
        CFRelease(session.value)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun CVImageBufferRef.jpeg(): ByteArray? {
    val picture = CIImage.imageWithCVImageBuffer(this)
    val cgImage = ciContext.createCGImage(picture, fromRect = picture.extent) ?: return null
    return try {
        UIImageJPEGRepresentation(UIImage.imageWithCGImage(cgImage), 0.92)?.toByteArray()
    } finally {
        CGImageRelease(cgImage)
    }
}

/** The picture as a bitmap no longer than [longestSide], scaled as it's read rather than after. */
@OptIn(ExperimentalForeignApi::class)
private fun CVImageBufferRef.bitmap(longestSide: Int): ImageBitmap? {
    val picture = CIImage.imageWithCVImageBuffer(this)
    val (width, height) = picture.extent.useContents { size.width to size.height }
    val longest = maxOf(width, height)
    if (longest <= 0.0) return null
    val scale = minOf(1.0, longestSide / longest)
    val scaled = if (scale < 1.0) picture.imageByApplyingTransform(CGAffineTransformMakeScale(scale, scale)) else picture
    val cgImage = ciContext.createCGImage(scaled, fromRect = scaled.extent) ?: return null
    return try {
        cgImage.toBitmap()?.asComposeImageBitmap()
    } finally {
        CGImageRelease(cgImage)
    }
}

/** The 8-bit YCbCr layouts a decoder gives, whose first plane is the luma. */
@OptIn(ExperimentalForeignApi::class)
private val lumaFirst = setOf(
    kCVPixelFormatType_420YpCbCr8BiPlanarVideoRange,
    kCVPixelFormatType_420YpCbCr8BiPlanarFullRange,
    kCVPixelFormatType_420YpCbCr8Planar,
    kCVPixelFormatType_420YpCbCr8PlanarFullRange,
)

/** The picture's brightness in [LUMA_CELL]-wide squares, read straight from its luma plane; `null` in any other layout. */
@OptIn(ExperimentalForeignApi::class)
private fun CVImageBufferRef.luma(): LumaFrame? {
    if (CVPixelBufferGetPixelFormatType(this) !in lumaFirst) return null
    if (CVPixelBufferLockBaseAddress(this, kCVPixelBufferLock_ReadOnly) != 0) return null
    try {
        val base = CVPixelBufferGetBaseAddressOfPlane(this, 0u) ?: return null
        val stride = CVPixelBufferGetBytesPerRowOfPlane(this, 0u).toInt()
        val cells = LumaCells(CVPixelBufferGetWidthOfPlane(this, 0u).toInt(), CVPixelBufferGetHeightOfPlane(this, 0u).toInt())
        val rows = cells.height * LUMA_CELL
        if (cells.width == 0 || rows == 0) return null
        val plane = base.readBytes(stride * rows)
        for (row in 0 until rows) cells.addRow(row, plane, row * stride)
        return cells.frame()
    } finally {
        CVPixelBufferUnlockBaseAddress(this, kCVPixelBufferLock_ReadOnly)
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun NSData.toByteArray(): ByteArray = ByteArray(length.toInt()).also { bytes ->
    if (bytes.isNotEmpty()) bytes.usePinned { memcpy(it.addressOf(0), this.bytes, length) }
}

@OptIn(ExperimentalForeignApi::class)
actual val platformKeyframeDecoder: KeyframeDecoder = object : KeyframeDecoder {
    override val isAvailable = true

    override suspend fun jpeg(keyframe: VideoFrame): ByteArray? = decoded(keyframe) { it.jpeg() }

    override suspend fun luma(keyframe: VideoFrame): LumaFrame? = decoded(keyframe) { it.luma() }

    private suspend fun <T> decoded(keyframe: VideoFrame, read: (CVImageBufferRef) -> T?): T? = withContext(Dispatchers.Default) {
        val format = keyframe.parameterSets?.let { VideoFormat.create(keyframe.codec, it) } ?: return@withContext null
        try {
            lastPicture(listOf(keyframe), format)?.let { image ->
                try {
                    read(image)
                } finally {
                    CFRelease(image)
                }
            }
        } finally {
            format.release()
        }
    }
}

/** A CoreMedia format description for a stream's parameter sets: SPS and PPS, or for H.265 VPS, SPS and PPS. */
@OptIn(ExperimentalForeignApi::class)
internal class VideoFormat private constructor(val description: CMFormatDescriptionRef) {
    fun release() = CFRelease(description)

    /** This format, once more to [release]. */
    fun retained(): VideoFormat = apply { CFRetain(description) }

    companion object {
        fun create(codec: VideoCodec, sets: List<ByteArray>): VideoFormat? {
            // One buffer holds them all, so a single pin covers every pointer.
            val joined = sets.fold(ByteArray(0)) { acc, set -> acc + set }
            return joined.usePinned { pinned ->
                memScoped {
                    val pointers = allocArray<CPointerVar<uint8_tVar>>(sets.size)
                    val sizes = allocArray<size_tVar>(sets.size)
                    var offset = 0
                    sets.forEachIndexed { i, set ->
                        pointers[i] = pinned.addressOf(offset).reinterpret()
                        sizes[i] = set.size.toULong()
                        offset += set.size
                    }
                    val description = alloc<CMFormatDescriptionRefVar>()
                    val count = sets.size.toULong()
                    val status = when (codec) {
                        VideoCodec.H264 -> CMVideoFormatDescriptionCreateFromH264ParameterSets(null, count, pointers, sizes, 4, description.ptr)
                        VideoCodec.H265 -> CMVideoFormatDescriptionCreateFromHEVCParameterSets(null, count, pointers, sizes, 4, null, description.ptr)
                    }
                    description.value?.takeIf { status == 0 }?.let(::VideoFormat)
                }
            }
        }
    }
}

private val PICTURE_TIMEOUT = 3.seconds

/** How often, and how many times, to look for a first picture that no later frame came to show. */
private val READY_CHECK = 50.milliseconds
private const val READY_CHECKS = 60

/** About a minute at 25 fps: past that, a snapshot would keep too much in memory to get one picture right. */
private const val MAX_FRAMES_KEPT = 1500
