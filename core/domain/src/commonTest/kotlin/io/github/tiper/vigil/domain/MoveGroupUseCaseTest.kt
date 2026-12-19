package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.ViewSettings
import io.github.tiper.vigil.domain.repository.SettingsRepository
import io.github.tiper.vigil.domain.usecase.MoveGroupUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraWallUseCase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest

class MoveGroupUseCaseTest {
    private val cameras = FakeCameraRepository()
    private val settings = object : SettingsRepository {
        val state = MutableStateFlow(ViewSettings())
        override fun observeViewSettings() = state
        override suspend fun updateViewSettings(transform: (ViewSettings) -> ViewSettings) = state.update(transform)
    }
    private val move = MoveGroupUseCase(cameras, settings)

    @Test
    fun groupsAreByNameUntilOneIsMoved() = runTest {
        have("street", "Garage", "Attic")
        assertEquals(listOf("Attic", "Garage", "street"), groups())

        move("street", 0)
        assertEquals(listOf("street", "Attic", "Garage"), groups())
    }

    @Test
    fun newGroupsComeAfterTheOnesInOrder() = runTest {
        have("Attic", "Garage", "Street")
        move("Street", 0)

        have("Attic", "Garage", "Street", "Barn", "Annex")
        assertEquals(listOf("Street", "Attic", "Garage", "Annex", "Barn"), groups())
    }

    @Test
    fun aGroupThatsGoneIsForgottenWithTheNextMove() = runTest {
        have("Attic", "Garage", "Street")
        move("Street", 0)

        have("Attic", "Street")
        assertEquals(listOf("Street", "Attic"), groups())
        move("Attic", 0)
        assertEquals(listOf("Attic", "Street"), settings.state.value.groupOrder)
    }

    @Test
    fun aGroupWithNoNameIsntOne() = runTest {
        // As a group typed as "://" is saved, or a backup can hold.
        have("Attic", "", " ")
        assertEquals(listOf("Attic"), groups())
    }

    @Test
    fun aMoveThatLeadsNowhereChangesNothing() = runTest {
        have("Attic", "Garage")
        move("Attic", -1)
        move("Garage", 2)
        move("Gone", 0)
        move("Attic", 0)
        assertEquals(ViewSettings(), settings.state.value)
    }

    private fun have(vararg groups: String) {
        cameras.cameras.value = groups.map { Camera(CameraId(it), it, StreamSource.Mjpeg("http://$it"), group = it) }
    }

    private suspend fun groups() = ObserveCameraWallUseCase(cameras, settings)().first().groups
}
