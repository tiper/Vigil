package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.domain.model.ViewSettings
import io.github.tiper.vigil.domain.repository.CameraFeedRepository
import io.github.tiper.vigil.domain.repository.SettingsRepository
import io.github.tiper.vigil.domain.usecase.ObservePreviewStatsUseCase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest

class ObservePreviewStatsUseCaseTest {
    private val settings = object : SettingsRepository {
        val state = MutableStateFlow(ViewSettings())
        override fun observeViewSettings() = state
        override suspend fun updateViewSettings(transform: (ViewSettings) -> ViewSettings) = state.update(transform)
    }

    private val measured = mutableListOf<StreamSource>()
    private val feeds = object : CameraFeedRepository {
        override fun frames(camera: Camera): Flow<CameraFeed> = emptyFlow()
        override fun encodedFrames(camera: Camera): Flow<CameraFeed> = emptyFlow()
        override fun retry(camera: Camera) = Unit
        override fun audio(camera: Camera): Flow<AudioChunk> = emptyFlow()
        override fun stats(camera: Camera): Flow<StreamStats?> {
            measured += camera.source
            return flowOf(StreamStats("H.264", 640, 360, 15.0, 1_000))
        }
    }

    private val camera = Camera(
        CameraId("a"),
        "Door",
        StreamSource.Rtsp("rtsp://door/main"),
        preview = StreamSource.Rtsp("rtsp://door/sub"),
    )

    @Test
    fun nothingWhileTheSettingIsOff() = runTest {
        assertEquals(null, ObservePreviewStatsUseCase(feeds, settings)(camera).first())
        assertEquals(emptyList(), measured)
    }

    @Test
    fun measuresThePreviewStreamWhileTheSettingIsOn() = runTest {
        settings.updateViewSettings { it.copy(showStreamStats = true) }
        assertEquals(640, ObservePreviewStatsUseCase(feeds, settings)(camera).first()?.width)
        assertEquals(listOf<StreamSource>(StreamSource.Rtsp("rtsp://door/sub")), measured)
    }
}
