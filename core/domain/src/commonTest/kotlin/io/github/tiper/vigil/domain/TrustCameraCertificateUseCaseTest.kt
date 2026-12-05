package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.forPreview
import io.github.tiper.vigil.domain.model.stream
import io.github.tiper.vigil.domain.usecase.TrustCameraCertificateUseCase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlinx.coroutines.test.runTest

class TrustCameraCertificateUseCaseTest {
    private val camera = Camera(
        id = CameraId("door"),
        name = "Door",
        source = StreamSource.Rtsp("rtsps://door/main"),
        preview = StreamSource.Rtsp("rtsps://door/sub"),
    )

    @Test
    fun remembersItAndKeepsTheRestOfTheCamera() = runTest {
        val repository = FakeCameraRepository().apply { save(camera) }
        TrustCameraCertificateUseCase(repository)(camera.id, "c189")
        assertEquals(listOf(camera.copy(certificate = "c189")), repository.cameras.value)
    }

    @Test
    fun aCameraThatWentAwayStaysAway() = runTest {
        val repository = FakeCameraRepository()
        TrustCameraCertificateUseCase(repository)(camera.id, "c189")
        assertEquals(emptyList(), repository.cameras.value)
    }

    @Test
    fun trustingOneReconnects() {
        assertNotEquals(camera.stream, camera.copy(certificate = "c189").stream)
    }

    @Test
    fun itsSmallerStreamNeedsTheSameCertificate() {
        assertEquals("c189", camera.copy(certificate = "c189").forPreview().stream.certificate)
    }
}
