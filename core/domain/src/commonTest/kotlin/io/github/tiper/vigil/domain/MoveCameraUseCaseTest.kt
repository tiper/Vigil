package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.usecase.MoveCameraUseCase
import io.github.tiper.vigil.domain.usecase.MoveCameraUseCase.Direction
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class MoveCameraUseCaseTest {
    private val repository = FakeCameraRepository().apply {
        cameras.value = listOf("a", "b", "c", "d").map { Camera(CameraId(it), it, StreamSource.Mjpeg("http://$it")) }
    }
    private val move = MoveCameraUseCase(repository)

    @Test
    fun movesWithinFullList() = runTest {
        move(CameraId("c"), Direction.Earlier, ids("a", "b", "c", "d"))

        assertEquals(ids("a", "c", "b", "d"), order())
    }

    @Test
    fun movesWithinFilteredSubsetKeepingOthersInPlace() = runTest {
        // Only a and d are visible; swapping them leaves b and c untouched.
        move(CameraId("a"), Direction.Later, ids("a", "d"))

        assertEquals(ids("d", "b", "c", "a"), order())
    }

    @Test
    fun placesAcrossSeveralSlots() = runTest {
        move(CameraId("d"), 0, ids("a", "b", "c", "d"))

        assertEquals(ids("d", "a", "b", "c"), order())
    }

    @Test
    fun placesWithinFilteredSubsetKeepingOthersInPlace() = runTest {
        move(CameraId("a"), 2, ids("a", "c", "d"))

        assertEquals(ids("c", "b", "d", "a"), order())
    }

    @Test
    fun ignoresMovesPastTheEdges() = runTest {
        move(CameraId("a"), Direction.Earlier, ids("a", "b", "c", "d"))
        move(CameraId("d"), Direction.Later, ids("a", "b", "c", "d"))

        assertEquals(ids("a", "b", "c", "d"), order())
    }

    private fun ids(vararg values: String) = values.map(::CameraId)

    private fun order() = repository.cameras.value.map { it.id }
}
