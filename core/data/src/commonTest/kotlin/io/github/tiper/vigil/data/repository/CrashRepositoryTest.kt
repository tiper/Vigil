package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.repository.CameraRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest

class CrashRepositoryTest {
    private val files = HashMap<String, String>()
    private val store = object : KeyValueStore {
        override suspend fun read(key: String) = files[key]

        override suspend fun write(key: String, value: String) {
            files[key] = value
        }

        override suspend fun delete(key: String) {
            files -= key
        }
    }
    private fun cameras(name: String) = object : CameraRepository {
        override fun observeCameras(): Flow<List<Camera>> = flowOf(listOf(Camera(CameraId("1"), name, StreamSource.Rtsp("rtsp://10.0.0.2/"))))
        override fun observeCamera(id: CameraId) = flowOf(null)
        override suspend fun save(camera: Camera) = Unit
        override suspend fun delete(id: CameraId) = Unit
        override suspend fun reorder(ids: List<CameraId>) = Unit
    }
    private val crashes = DefaultCrashRepository(store, cameras("Front door"))

    @Test
    fun aKeptReportIsWrittenAtOnceAndCleanedOnTheWayOut() = runTest {
        crashes.keep("Front door failed at rtsp://admin:secret@192.168.1.4/live")

        assertEquals(1, files.size, "written before keep returns")
        assertEquals("<camera> failed at rtsp://<address>", crashes.waiting())
    }

    @Test
    fun aReportLosesHomeFolders() = runTest {
        crashes.keep("Can't read /Users/alice/cams.json")

        assertEquals("Can't read ~/cams.json", crashes.waiting())
    }

    @Test
    fun aHomeFolderGoesEvenWhenACameraIsNamedLikeIt() = runTest {
        val crashes = DefaultCrashRepository(store, cameras("home"))
        crashes.keep("Can't read /home/alice/file, home is offline")

        assertEquals("Can't read ~/file, <camera> is offline", crashes.waiting())
    }

    @Test
    fun aForgottenReportIsGone() = runTest {
        crashes.keep("Error")
        crashes.forget()

        assertNull(crashes.waiting())
    }
}
