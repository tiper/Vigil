package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.forPreview
import io.github.tiper.vigil.domain.repository.CameraFeedRepository
import io.github.tiper.vigil.domain.repository.OnvifRepository
import io.github.tiper.vigil.domain.service.KeyframeDecoder
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * One still JPEG of a camera, for places that can't play video: a frame of its picture or, for a
 * video stream, the snapshot the camera gives over ONVIF or else a keyframe. `null` if none arrives.
 */
@Inject
class TakeCameraPictureUseCase(
    private val feedRepository: CameraFeedRepository,
    private val onvifRepository: OnvifRepository,
    private val keyframes: KeyframeDecoder,
) {
    suspend operator fun invoke(camera: Camera): ByteArray? = withTimeoutOrNull(TIMEOUT) {
        val feed = camera.forPreview()
        val frame = if (feed.source is StreamSource.Rtsp) {
            null
        } else {
            // The feed reports failures and reconnects for ever, so the first answer is all we wait for.
            feedRepository.frames(feed).first { it !is CameraFeed.Connecting } as? CameraFeed.Frame
        }
        frame?.jpeg
            ?: withTimeoutOrNull(SNAPSHOT_TIMEOUT) { camera.onvif?.let { onvifRepository.snapshot(it, camera.credentials) } }
            ?: keyframe(feed)
    }

    private suspend fun keyframe(camera: Camera): ByteArray? = when {
        camera.source !is StreamSource.Rtsp || !keyframes.isAvailable -> null
        else -> {
            // As above, a failure won't turn into a picture in the time there is.
            val first = feedRepository.encodedFrames(camera).first { it is CameraFeed.Failed || (it is CameraFeed.Video && it.frame.isKeyframe) }
            (first as? CameraFeed.Video)?.let { keyframes.jpeg(it.frame) }
        }
    }

    private companion object {
        /** Cars expect content within 10 seconds. */
        val TIMEOUT = 8.seconds

        /** Leaves a keyframe the rest of the time. */
        val SNAPSHOT_TIMEOUT = 3.seconds
    }
}
