package io.github.tiper.vigil.domain

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.forPreview
import io.github.tiper.vigil.domain.usecase.SaveCameraUseCase
import io.github.tiper.vigil.domain.usecase.SaveCameraUseCase.Result
import io.github.tiper.vigil.domain.usecase.SaveCameraUseCase.ValidationError
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

class SaveCameraUseCaseTest {
    private val repository = FakeCameraRepository()
    private val saveCamera = SaveCameraUseCase(repository)

    @Test
    fun savesValidCameraWithGeneratedId() = runTest {
        val result = saveCamera(params(name = "  Garage  "))

        val saved = assertIs<Result.Saved>(result).camera
        assertEquals("Garage", saved.name)
        assertEquals(listOf(saved), repository.cameras.value)
    }

    @Test
    fun keepsExistingIdWhenEditing() = runTest {
        val result = saveCamera(params(id = CameraId("cam-1")))

        assertEquals(CameraId("cam-1"), assertIs<Result.Saved>(result).camera.id)
    }

    @Test
    fun dropsCredentialsWithoutUsername() = runTest {
        val result = saveCamera(params(credentials = Credentials("", "secret")))

        assertNull(assertIs<Result.Saved>(result).camera.credentials)
    }

    @Test
    fun rejectsBlankNameAndMalformedUrl() = runTest {
        val result = saveCamera(params(name = " ", source = StreamSource.Mjpeg("not a url")))

        assertEquals(
            setOf(ValidationError.BlankName, ValidationError.InvalidUrl),
            assertIs<Result.Invalid>(result).errors,
        )
        assertEquals(emptyList(), repository.cameras.value)
    }

    @Test
    fun rejectsSchemeThatDoesNotMatchProtocol() = runTest {
        val result = saveCamera(params(source = StreamSource.Rtsp("http://192.168.1.10/live")))

        assertEquals(setOf(ValidationError.UrlSchemeMismatch), assertIs<Result.Invalid>(result).errors)
    }

    @Test
    fun keepsPreviewInTheMainStreamsProtocol() = runTest {
        val result = saveCamera(params(source = StreamSource.Rtsp("rtsp://cam/101"), previewUrl = " rtsp://cam/102 "))

        val camera = assertIs<Result.Saved>(result).camera
        assertEquals(StreamSource.Rtsp("rtsp://cam/102"), camera.preview)
        assertEquals(StreamSource.Rtsp("rtsp://cam/102"), camera.forPreview().source)
    }

    @Test
    fun aPhoneCameraAddedByHandStillGetsItsSmallerStreamOnGrids() {
        val phone = Camera(CameraId("p"), "Huawei", StreamSource.Rtsp("rtsp://192.0.2.124:8554/camera"))
        assertEquals(StreamSource.Rtsp("rtsp://192.0.2.124:8555/camera"), phone.forPreview().source)
        // Any other camera without a lighter stream is shown whole.
        val other = Camera(CameraId("o"), "Yi", StreamSource.Rtsp("rtsp://192.0.2.50:554/ch0"))
        assertEquals(other, other.forPreview())
    }

    @Test
    fun dropsBlankOrSamePreview() = runTest {
        val blank = saveCamera(params(source = StreamSource.Rtsp("rtsp://cam/101"), previewUrl = "  "))
        val same = saveCamera(params(source = StreamSource.Rtsp("rtsp://cam/101"), previewUrl = "rtsp://cam/101"))

        assertNull(assertIs<Result.Saved>(blank).camera.preview)
        assertNull(assertIs<Result.Saved>(same).camera.preview)
    }

    @Test
    fun rejectsPreviewOfAnotherKind() = runTest {
        val result = saveCamera(params(source = StreamSource.Rtsp("rtsp://cam/101"), previewUrl = "http://cam/sub"))

        assertEquals(setOf(ValidationError.InvalidPreviewUrl), assertIs<Result.Invalid>(result).errors)
    }

    private fun params(
        id: CameraId? = null,
        name: String = "Front door",
        source: StreamSource = StreamSource.Mjpeg("http://192.168.1.10/video.cgi"),
        credentials: Credentials? = null,
        previewUrl: String? = null,
    ) = SaveCameraUseCase.Params(id, name, source, credentials, previewUrl)

    @Test
    fun unifiProtectAddressesBecomeThePlainOne() = runTest {
        val result = saveCamera(
            SaveCameraUseCase.Params(
                id = null,
                name = "Porch",
                source = StreamSource.Rtsp("rtsps://10.0.0.1:7441/AbCd1234?enableSrtp"),
                credentials = null,
            ),
        )
        assertEquals(StreamSource.Rtsp("rtsp://10.0.0.1:7447/AbCd1234"), (result as SaveCameraUseCase.Result.Saved).camera.source)
    }

    @Test
    fun anotherCameraOnProtectsPortKeepsItsTls() = runTest {
        val result = saveCamera(params(source = StreamSource.Rtsp("rtsps://192.0.2.1:7441/live")))
        assertEquals(StreamSource.Rtsp("rtsps://192.0.2.1:7441/live"), (result as SaveCameraUseCase.Result.Saved).camera.source)
    }

    @Test
    fun aProtectAddressWithAFragmentBecomesThePlainOne() = runTest {
        val result = saveCamera(params(source = StreamSource.Rtsp("rtsps://192.0.2.1:7441/AbCd1234?enableSrtp#view")))
        assertEquals(StreamSource.Rtsp("rtsp://192.0.2.1:7447/AbCd1234"), (result as SaveCameraUseCase.Result.Saved).camera.source)
    }

    @Test
    fun enableSrtpOnlyInTheFragmentKeepsItsTls() = runTest {
        for (url in listOf(
            "rtsps://192.0.2.1:7441/live?a=1#&enableSrtp",
            "rtsps://192.0.2.1:7441/live#x?enableSrtp",
            "rtsps://192.0.2.1#x:7441/live?enableSrtp",
            "rtsps://192.0.2.1?x:7441/live?enableSrtp",
        )) {
            val result = saveCamera(params(source = StreamSource.Rtsp(url)))
            assertEquals(StreamSource.Rtsp(url), (result as SaveCameraUseCase.Result.Saved).camera.source)
        }
    }
}
