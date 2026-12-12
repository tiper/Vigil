package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.CameraModel
import io.github.tiper.vigil.domain.model.StreamPaths
import io.github.tiper.vigil.domain.repository.LearnedStreamPathsRepository

/**
 * Remembers where a camera of this kind serves its streams, once one was seen to play there, so
 * [DetectCameraStreamsUseCase] tries that first for the next. Nothing comes of a failure to: the
 * camera is saved all the same.
 */
@Inject
class LearnStreamPathsUseCase(private val learned: LearnedStreamPathsRepository) {
    suspend operator fun invoke(camera: CameraModel, paths: StreamPaths) {
        catching { learned.learn(camera, paths) }
    }
}
