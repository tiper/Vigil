package io.github.tiper.vigil.ui.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.cinterop.CValue
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.readValue
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryOptionMixWithOthers
import platform.AVFAudio.AVAudioSessionCategoryPlayback
import platform.AVFAudio.AVAudioSessionModeMoviePlayback
import platform.AVFAudio.setActive
import platform.AVFoundation.AVSampleBufferDisplayLayer
import platform.AVKit.AVPictureInPictureController
import platform.AVKit.AVPictureInPictureControllerContentSource
import platform.AVKit.AVPictureInPictureControllerDelegateProtocol
import platform.AVKit.AVPictureInPictureSampleBufferPlaybackDelegateProtocol
import platform.AVKit.create
import platform.CoreMedia.CMTime
import platform.CoreMedia.CMTimeRange
import platform.CoreMedia.CMTimeRangeMake
import platform.CoreMedia.CMVideoDimensions
import platform.CoreMedia.kCMTimeNegativeInfinity
import platform.CoreMedia.kCMTimePositiveInfinity
import platform.darwin.NSObject

@Composable
actual fun rememberPictureInPicture(available: Boolean, portrait: Boolean): PictureInPicture {
    if (!AVPictureInPictureController.isPictureInPictureSupported()) return NoPictureInPicture
    val pictureInPicture = remember { LayerPictureInPicture() }
    pictureInPicture.available = available
    DisposableEffect(pictureInPicture) { onDispose(pictureInPicture::release) }
    return pictureInPicture
}

/**
 * The system's picture-in-picture, showing the layer an H.264 or H.265 camera's picture is
 * drawn into; other feeds draw through Compose, which it can't show.
 */
@OptIn(ExperimentalForeignApi::class)
internal class LayerPictureInPicture : PictureInPicture {
    override var isActive by mutableStateOf(false)
    var available by mutableStateOf(false)
    private var layer by mutableStateOf<AVSampleBufferDisplayLayer?>(null)
    private var controller: AVPictureInPictureController? = null

    override val canEnter: Boolean get() = available && layer != null

    private val events = object : NSObject(), AVPictureInPictureControllerDelegateProtocol {
        override fun pictureInPictureControllerWillStartPictureInPicture(pictureInPictureController: AVPictureInPictureController) {
            isActive = true
        }

        override fun pictureInPictureControllerDidStopPictureInPicture(pictureInPictureController: AVPictureInPictureController) {
            isActive = false
        }
    }

    /** A live camera: always playing, with no timeline to skip about. */
    private val playback = object : NSObject(), AVPictureInPictureSampleBufferPlaybackDelegateProtocol {
        override fun pictureInPictureController(pictureInPictureController: AVPictureInPictureController, setPlaying: Boolean) = Unit

        override fun pictureInPictureControllerTimeRangeForPlayback(pictureInPictureController: AVPictureInPictureController): CValue<CMTimeRange> =
            CMTimeRangeMake(kCMTimeNegativeInfinity.readValue(), kCMTimePositiveInfinity.readValue())

        override fun pictureInPictureControllerIsPlaybackPaused(pictureInPictureController: AVPictureInPictureController): Boolean = false

        override fun pictureInPictureController(
            pictureInPictureController: AVPictureInPictureController,
            didTransitionToRenderSize: CValue<CMVideoDimensions>,
        ) = Unit

        override fun pictureInPictureController(
            pictureInPictureController: AVPictureInPictureController,
            skipByInterval: CValue<CMTime>,
            completionHandler: () -> Unit,
        ) = completionHandler()
    }

    /** The camera's picture is drawn into [layer] now. */
    fun attach(layer: AVSampleBufferDisplayLayer) {
        if (this.layer == layer) return
        controller?.delegate = null
        this.layer = layer
        // The system only shows picture-in-picture for an app that's playing.
        AVAudioSession.sharedInstance().apply {
            setCategory(AVAudioSessionCategoryPlayback, AVAudioSessionModeMoviePlayback, AVAudioSessionCategoryOptionMixWithOthers, null)
            setActive(true, null)
        }
        controller = AVPictureInPictureController(
            contentSource = AVPictureInPictureControllerContentSource.create(sampleBufferDisplayLayer = layer, playbackDelegate = playback),
        ).apply {
            delegate = events
            // Only its button starts it, as on Android: leaving the app just leaves it.
            canStartPictureInPictureAutomaticallyFromInline = false
        }
    }

    fun detach(layer: AVSampleBufferDisplayLayer) {
        if (this.layer != layer) return
        release()
    }

    fun release() {
        controller?.stopPictureInPicture()
        controller?.delegate = null
        controller = null
        layer = null
        isActive = false
    }

    override fun enter() {
        if (available) controller?.startPictureInPicture()
    }
}
