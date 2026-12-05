package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.Rotation
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.usecase.RotateCameraUseCase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest

class RotateCameraUseCaseTest {
    private val camera = Camera(
        id = CameraId("door"),
        name = "Door",
        source = StreamSource.Rtsp("rtsp://door/main"),
        orientation = PictureOrientation(mirrored = true),
    )

    @Test
    fun turnsThePictureAQuarterAndKeepsItsMirror() = runTest {
        val repository = FakeCameraRepository().apply { save(camera) }
        RotateCameraUseCase(repository)(camera.id)
        assertEquals(listOf(camera.copy(orientation = PictureOrientation(Rotation.Quarter, mirrored = true))), repository.cameras.value)
    }

    @Test
    fun quickPressesAllCount() = runTest {
        val repository = FakeCameraRepository().apply { save(camera) }
        val rotate = RotateCameraUseCase(repository)
        List(3) { launch { rotate(camera.id) } }.joinAll()
        assertEquals(Rotation.ThreeQuarters, repository.cameras.value.single().orientation.rotation)
    }

    @Test
    fun aCameraThatWentAwayStaysAway() = runTest {
        val repository = FakeCameraRepository()
        RotateCameraUseCase(repository)(camera.id)
        assertEquals(emptyList(), repository.cameras.value)
    }

    @Test
    fun eachPressTurnsAQuarterClockwiseAndComesBackRound() {
        assertEquals(
            listOf(Rotation.Quarter, Rotation.Half, Rotation.ThreeQuarters, Rotation.None),
            generateSequence(Rotation.None) { it.clockwise }.drop(1).take(4).toList(),
        )
    }
}
