package io.github.tiper.vigil.testing

import io.github.tiper.vigil.domain.model.CameraModel
import io.github.tiper.vigil.domain.model.StreamPaths
import io.github.tiper.vigil.domain.repository.LearnedStreamPathsRepository

/** Learned stream paths kept in memory by model, the latest first, as the device's store keeps them. */
class InMemoryLearnedPaths : LearnedStreamPathsRepository {
    val all = LinkedHashMap<CameraModel, List<StreamPaths>>()

    override suspend fun learned(camera: CameraModel): List<StreamPaths> = all[camera.copy(firmware = null)].orEmpty()

    override suspend fun learn(camera: CameraModel, paths: StreamPaths) {
        all[camera.copy(firmware = null)] = listOf(paths) + learned(camera)
    }
}
