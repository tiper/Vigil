package io.github.tiper.vigil.domain.usecase

import dev.zacsweers.metro.Inject
import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.domain.model.forPreview
import io.github.tiper.vigil.domain.repository.CameraFeedRepository
import io.github.tiper.vigil.domain.repository.SettingsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

@Inject
class ObserveCameraFeedUseCase(private val feedRepository: CameraFeedRepository) {
    operator fun invoke(camera: Camera): Flow<CameraFeed> = feedRepository.frames(camera)
}

/** Tries a failing camera again now, instead of waiting for its next attempt. */
@Inject
class RetryCameraFeedUseCase(private val feedRepository: CameraFeedRepository) {
    operator fun invoke(camera: Camera) = feedRepository.retry(camera)
}

@Inject
class ObserveStreamStatsUseCase(private val feedRepository: CameraFeedRepository) {
    operator fun invoke(camera: Camera): Flow<StreamStats?> = feedRepository.stats(camera)
}

/** A grid tile's stream stats, from the stream it shows, while the setting is on; otherwise `null`. */
@Inject
class ObservePreviewStatsUseCase(private val feedRepository: CameraFeedRepository, private val settings: SettingsRepository) {
    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(camera: Camera): Flow<StreamStats?> = settings.observeViewSettings()
        .map { it.showStreamStats }
        .distinctUntilChanged()
        .flatMapLatest { show -> if (show) feedRepository.stats(camera.forPreview()) else flowOf(null) }
}

@Inject
class ObserveCameraAudioUseCase(private val feedRepository: CameraFeedRepository) {
    operator fun invoke(camera: Camera): Flow<AudioChunk> = feedRepository.audio(camera)
}
