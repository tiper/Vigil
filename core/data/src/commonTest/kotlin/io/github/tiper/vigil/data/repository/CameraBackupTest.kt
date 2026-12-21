package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.di.DataProviders
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.MotionSettings
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.TalkLoudness
import io.github.tiper.vigil.domain.repository.CameraRepository
import io.github.tiper.vigil.domain.repository.InvalidBackupException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.runTest

class CameraBackupTest {
    private val front = Camera(
        id = CameraId("3f1c2a9e-7b4d-4e8a-9c61-2d5f0b8e4a17"),
        name = "Front door",
        source = StreamSource.Rtsp("rtsp://10.0.0.5/main"),
        preview = StreamSource.Rtsp("rtsp://10.0.0.5/sub"),
        credentials = Credentials("admin", "secret"),
        group = "Outside",
        onvif = OnvifBinding("http://10.0.0.5/onvif/device_service", "main", supportsPtz = true),
        motion = MotionSettings(enabled = true, alertFor = setOf(Detection.Person, Detection.Vehicle)),
        talkLoudness = TalkLoudness.Loud,
        certificate = "c189d51d",
    )
    private val garage = Camera(CameraId(GARAGE), "Garage", StreamSource.Mjpeg("http://10.0.0.6/video"))

    private fun backups(cameras: CameraRepository) = DefaultCameraBackupRepository(cameras, DataProviders.provideJson())

    @Test
    fun readsBackupsWrittenOverSeveralLines() = runTest {
        val restored = Cameras()
        val backup = """
            {
                "format": "vigil-cameras",
                "version": 1,
                "cameras": [
                    {
                        "id": "$GARAGE",
                        "name": "Garage",
                        "protocol": "mjpeg",
                        "url": "http://10.0.0.6/video",
                        "fromANewerVersion": true
                    }
                ]
            }
        """
        assertEquals(1, backups(restored).import(backup))
        assertEquals("Garage", restored.cameras.value.single().name)
    }

    @Test
    fun restoresEverythingItSaved() = runTest {
        val backup = backups(Cameras(front, garage)).export()

        val restored = Cameras(garage.copy(name = "Old name"))
        assertEquals(2, backups(restored).import(backup))

        assertEquals(listOf(garage, front), restored.cameras.value)
    }

    @Test
    fun keepsLeavingPlainMotionOutAsOlderVersionsSaidIt() = runTest {
        val restored = Cameras()
        val backup = """{"format": "vigil-cameras", "version": 1, "cameras": [{"id": "$GARAGE", "name": "Garage", "protocol": "mjpeg",
            "url": "http://10.0.0.6/video", "motion": {"enabled": true, "namedOnly": true}}]}"""

        backups(restored).import(backup)

        assertEquals(Detection.named.toSet(), restored.cameras.value.single().motion.alertFor)
    }

    @Test
    fun refusesOtherFiles() = runTest {
        val backups = backups(Cameras())
        assertFailsWith<InvalidBackupException> { backups.import("not json") }
        assertFailsWith<InvalidBackupException> { backups.import("""{"cameras": []}""") }
        assertFailsWith<InvalidBackupException> { backups.import("""{"format": "something-else", "version": 1, "cameras": []}""") }
        assertFailsWith<InvalidBackupException> { backups.import("""{"format": "vigil-cameras", "version": 99, "cameras": []}""") }
    }

    @Test
    fun refusesCamerasWithIdsVigilDoesntMake() = runTest {
        val restored = Cameras(garage)
        for (id in listOf("../evil", "garage", "$GARAGE/../x", "", GARAGE.uppercase())) {
            val backup = """{"format": "vigil-cameras", "version": 1, "cameras": [
                {"id": "$GARAGE", "name": "Garage", "protocol": "mjpeg", "url": "http://192.0.2.6/video"},
                {"id": "$id", "name": "Evil", "protocol": "mjpeg", "url": "http://192.0.2.7/video"}]}"""

            assertFailsWith<InvalidBackupException>(id) { backups(restored).import(backup) }
        }
        assertEquals(listOf(garage), restored.cameras.value)
    }

    private class Cameras(vararg initial: Camera) : CameraRepository {
        val cameras = MutableStateFlow(initial.toList())
        override fun observeCameras(): Flow<List<Camera>> = cameras
        override fun observeCamera(id: CameraId): Flow<Camera?> = cameras.map { list -> list.firstOrNull { it.id == id } }
        override suspend fun save(camera: Camera) = cameras.update { list ->
            if (list.any { it.id == camera.id }) list.map { if (it.id == camera.id) camera else it } else list + camera
        }
        override suspend fun delete(id: CameraId) = cameras.update { list -> list.filterNot { it.id == id } }
        override suspend fun reorder(ids: List<CameraId>) = Unit
    }
}

private const val GARAGE = "8b0e6f42-15c3-4d9a-a7e8-61f2c4b9d035"
