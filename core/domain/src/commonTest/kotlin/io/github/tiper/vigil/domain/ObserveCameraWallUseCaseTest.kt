package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.GridLayout
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.ViewSettings
import io.github.tiper.vigil.domain.repository.SettingsRepository
import io.github.tiper.vigil.domain.usecase.ObserveCameraWallUseCase
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ObserveCameraWallUseCaseTest {
    private val cameras = FakeCameraRepository().apply {
        cameras.value = listOf(
            camera("front", group = "Outside"),
            camera("hall", group = null),
            camera("garden", group = "outside-back"),
            camera("drive", group = "Outside"),
        )
    }
    private val settings = object : SettingsRepository {
        val state = MutableStateFlow(ViewSettings())
        override fun observeViewSettings() = state
        override suspend fun updateViewSettings(transform: (ViewSettings) -> ViewSettings) = state.update(transform)
    }
    private val observeWall = ObserveCameraWallUseCase(cameras, settings)

    @Test
    fun listsDistinctGroupsAndFiltersBySelection() = runTest {
        settings.state.value = ViewSettings(group = "Outside")

        val wall = observeWall().first()

        assertEquals(listOf("Outside", "outside-back"), wall.groups)
        assertEquals(listOf("front", "drive"), wall.cameras.map { it.name })
    }

    @Test
    fun unknownGroupFallsBackToAll() = runTest {
        settings.state.value = ViewSettings(group = "Gone")

        val wall = observeWall().first()

        assertEquals(4, wall.cameras.size)
        assertNull(wall.settings.group)
    }

    @Test
    fun autoLayoutPicksSmallestSquareGrid() {
        assertEquals(listOf(1, 4, 4, 9, 16, 16), listOf(1, 2, 4, 5, 10, 30).map(GridLayout.Auto::camerasPerPage))
        assertEquals(4, GridLayout.TwoByTwo.camerasPerPage(30))
    }

    private fun camera(name: String, group: String?) =
        Camera(CameraId(name), name, StreamSource.Mjpeg("http://$name"), group = group)
}
