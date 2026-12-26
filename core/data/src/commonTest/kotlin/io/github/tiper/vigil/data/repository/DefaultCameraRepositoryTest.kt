package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.di.DataProviders
import io.github.tiper.vigil.data.local.CameraLocalDataSource
import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.data.platform.PlainSecretStore
import io.github.tiper.vigil.data.sync.CameraRecords
import io.github.tiper.vigil.data.sync.SyncLocalDataSource
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.StreamSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield

class DefaultCameraRepositoryTest {
    /** Files in memory that count what's read and written. */
    private class Files : KeyValueStore {
        val files = HashMap<String, String>()
        val reads = HashMap<String, Int>()
        val writes = HashMap<String, Int>()
        var onWrite: suspend (key: String) -> Unit = {}

        override suspend fun read(key: String): String? {
            reads[key] = (reads[key] ?: 0) + 1
            return files[key]
        }

        override suspend fun write(key: String, value: String) {
            writes[key] = (writes[key] ?: 0) + 1
            files[key] = value
            onWrite(key)
        }

        override suspend fun delete(key: String) {
            files -= key
        }
    }

    private val json = DataProviders.provideJson()
    private val files = Files()
    private val repository = repository()

    private fun repository() = DefaultCameraRepository(
        CameraLocalDataSource(files, PlainSecretStore(files), json, Dispatchers.Unconfined),
        SyncLocalDataSource(files, PlainSecretStore(files), json, Dispatchers.Unconfined),
        CameraRecords(json),
    )

    private fun camera(id: String, name: String = id) = Camera(CameraId(id), name, StreamSource.Mjpeg("http://10.0.0.5/$id"))

    @Test
    fun savingWhatIsAlreadyThereWritesAndSendsNothing() = runTest {
        val front = camera("front")
        repository.save(front)
        val writes = files.writes.toMap()
        val records = mutableListOf<Any>()
        backgroundScope.launch { repository.records.toList(records) }
        runCurrent()

        repository.save(front)
        repository.reorder(listOf(front.id))
        runCurrent()

        assertEquals(writes, files.writes.toMap())
        assertEquals(1, records.size)
    }

    @Test
    fun savingManyWritesOnce() = runTest {
        repository.observeCameras().first()
        val before = files.writes["cameras.json"] ?: 0

        repository.saveAll(listOf(camera("front"), camera("garage"), camera("hall")))

        assertEquals(before + 1, files.writes["cameras.json"])
        assertEquals(listOf("front", "garage", "hall"), repository.observeCameras().first().map { it.id.value })
    }

    @Test
    fun importingABackupWritesOnce() = runTest {
        // Backups only take ids of the shape Vigil makes.
        val front = "1d6b8f3a-52e4-4c07-b9a1-7e3f0d2c6b58"
        val garage = "c4a92e17-0b6d-4f38-8e5c-93d1a7f2b046"
        val backup = DefaultCameraBackupRepository(repository, json)
        repository.saveAll(listOf(camera(front), camera(garage, name = "Garage")))
        val exported = backup.export()
        repository.delete(CameraId(front))
        repository.save(camera(garage, name = "Old name"))
        val before = files.writes.getValue("cameras.json")

        assertEquals(2, backup.import(exported))

        assertEquals(before + 1, files.writes["cameras.json"])
        assertEquals(listOf(garage, front), repository.observeCameras().first().map { it.id.value })
        assertEquals("Garage", repository.observeCamera(CameraId(garage)).first()?.name)
    }

    @Test
    fun anEditAndItsStampAreWrittenTogether() = runTest {
        repository.save(camera("front"))
        val records = repository.records.first()

        val restarted = repository()

        assertEquals(1, files.writes["cameras.json"])
        assertEquals(null, files.writes["sync-stamps.json"])
        assertEquals(records, restarted.records.first())
    }

    @Test
    fun writingDoesNotReadTheFileAgain() = runTest {
        repository.save(camera("front"))
        val reads = files.reads["cameras.json"]

        repository.save(camera("garage"))
        repository.delete(CameraId("front"))

        assertEquals(reads, files.reads["cameras.json"])
    }

    @Test
    fun aRemovedCameraTakesItsPasswordWithIt() = runTest {
        repository.save(camera("front").copy(credentials = Credentials("admin", "x")))
        assertEquals(1, files.files.keys.count { it.endsWith(".password") })

        repository.delete(CameraId("front"))

        assertEquals(0, files.files.keys.count { it.endsWith(".password") })
    }

    @Test
    fun anEditCancelledHalfwayIsSavedWhole() = runTest {
        val old = camera("front").copy(credentials = Credentials("admin", "old"))
        val new = old.copy(source = StreamSource.Mjpeg("http://10.0.0.6/front"), credentials = Credentials("admin", "new"))
        for (halfway in listOf("secret.camera.front.password", "cameras.json")) {
            repository.save(old)
            val edit = launch { repository.save(new) }
            files.onWrite = { key ->
                if (key == halfway) {
                    edit.cancel()
                    yield()
                }
            }
            edit.join()
            files.onWrite = {}

            assertEquals(listOf(new), repository.observeCameras().first(), "cancelled at $halfway")
            assertEquals(listOf(new), repository().observeCameras().first(), "cancelled at $halfway, after a restart")
        }
    }
}
