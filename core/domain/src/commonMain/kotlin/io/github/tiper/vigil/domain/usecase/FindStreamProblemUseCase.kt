package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.isSignInRefused
import io.github.tiper.vigil.domain.repository.CameraFeedRepository
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Why a camera's video won't play, or `null` if it does. A still from [TakeCameraPictureUseCase]
 * doesn't tell: a camera gives it over HTTP, with another sign-in and another address than its
 * RTSP stream. This opens the stream the way the viewer will, on the connection it will share.
 */
@Inject
class FindStreamProblemUseCase(private val feedRepository: CameraFeedRepository) {
    suspend operator fun invoke(camera: Camera): FeedFailure? {
        if (camera.source !is StreamSource.Rtsp) return null
        var problem = FeedFailure.Unreachable
        val settled = withTimeoutOrNull(PATIENCE) {
            feedRepository.frames(camera).first {
                if (it is CameraFeed.Failed) problem = it.failure
                // Anything else that fails may work on the next try, as a camera just waking does.
                it is CameraFeed.Video || it is CameraFeed.PlatformPlayback || (it is CameraFeed.Failed && it.failure.isLasting)
            }
        }
        return problem.takeIf { settled == null || settled is CameraFeed.Failed }
    }

    private val FeedFailure.isLasting: Boolean
        get() = isSignInRefused || this == FeedFailure.NotFound || this == FeedFailure.Unsupported ||
            this == FeedFailure.NewCertificate || this == FeedFailure.ChangedCertificate

    private companion object {
        /** Past the 10 seconds a silent camera is given to answer, and a little for what it's asked then. */
        val PATIENCE = 15.seconds
    }
}
