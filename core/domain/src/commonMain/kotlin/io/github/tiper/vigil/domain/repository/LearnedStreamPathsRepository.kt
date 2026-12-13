package io.github.tiper.vigil.domain.repository

import io.github.tiper.vigil.domain.model.CameraModel
import io.github.tiper.vigil.domain.model.StreamPaths

/**
 * Stream paths users of this device typed for cameras detection couldn't place, kept by model so
 * the next camera of that model is found at once. Only paths: no address and no sign-in.
 */
interface LearnedStreamPathsRepository {
    /** What was learned for cameras like [camera], the latest first. */
    suspend fun learned(camera: CameraModel): List<StreamPaths>

    /** Remembers [paths] for cameras like [camera], which has to say its model. */
    suspend fun learn(camera: CameraModel, paths: StreamPaths)

    /** Learns nothing, for where nothing is kept. */
    object None : LearnedStreamPathsRepository {
        override suspend fun learned(camera: CameraModel): List<StreamPaths> = emptyList()

        override suspend fun learn(camera: CameraModel, paths: StreamPaths) = Unit
    }
}
