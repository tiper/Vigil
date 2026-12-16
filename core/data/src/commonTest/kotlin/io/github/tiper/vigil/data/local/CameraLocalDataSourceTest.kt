package io.github.tiper.vigil.data.local

import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.data.platform.Secret
import io.github.tiper.vigil.data.platform.SecretStore
import io.github.tiper.vigil.data.sync.SyncStamp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

class CameraLocalDataSourceTest {
    private val files = MapStore()
    private val secrets = MapSecrets()
    private val dataSource = CameraLocalDataSource(files, secrets, Json, Dispatchers.Unconfined)

    @Test
    fun passwordsGoToSecretStoreNotJson() = runTest {
        dataSource.write(listOf(camera("a", password = "hunter2")), emptyMap())

        assertFalse("hunter2" in files.values.getValue("cameras.json"))
        assertEquals("hunter2", secrets.values["camera.a.password"])
        assertEquals("hunter2", dataSource.read().cameras.single().password)
    }

    @Test
    fun migratesLegacyPlainTextPasswords() = runTest {
        files.values["cameras.json"] = Json.encodeToString(listOf(camera("a", password = "legacy")))

        assertEquals("legacy", dataSource.read().cameras.single().password)
        assertFalse("legacy" in files.values.getValue("cameras.json"))
        assertEquals("legacy", secrets.values["camera.a.password"])
    }

    @Test
    fun movesPasswordsOutOfStoredAddresses() = runTest {
        files.values["cameras.json"] = Json.encodeToString(listOf(camera("a", password = null).copy(url = "rtsp://admin:legacy@10.0.0.5/main")))

        val read = dataSource.read().cameras.single()

        assertEquals("rtsp://10.0.0.5/main", read.url)
        assertEquals("admin" to "legacy", read.username to read.password)
        assertFalse("legacy" in files.values.getValue("cameras.json"))
        assertEquals("legacy", secrets.values["camera.a.password"])
    }

    @Test
    fun deletesSecretsOfRemovedOrClearedCameras() = runTest {
        dataSource.write(listOf(camera("a", password = "x"), camera("b", password = "y")), emptyMap())

        dataSource.write(listOf(camera("a", password = null)), emptyMap())

        assertEquals(emptyMap(), secrets.values)
        assertNull(dataSource.read().cameras.single().password)
    }

    @Test
    fun aPasswordThatCantBeReadSurvivesSaving() = runTest {
        dataSource.write(listOf(camera("a", password = "x")), emptyMap())
        val restarted = CameraLocalDataSource(files, secrets, Json, Dispatchers.Unconfined)
        secrets.readable = false

        val cameras = restarted.read().cameras
        restarted.write(cameras.map { it.copy(password = it.password.orEmpty()) }, emptyMap())

        assertEquals("x", secrets.values["camera.a.password"])
    }

    @Test
    fun aPasswordThatCantBeReadSurvivesMovingAnothers() = runTest {
        dataSource.write(listOf(camera("a", password = "x"), camera("b", password = "y").copy(name = "rtsp://admin:hunter22@192.0.2.5/live")), emptyMap())
        val restarted = CameraLocalDataSource(files, secrets, Json, Dispatchers.Unconfined)
        secrets.readable = false

        assertEquals("192.0.2.5", restarted.read().cameras.last().name)
        assertEquals("x", secrets.values["camera.a.password"])
        assertFalse(files.values.values.any { "hunter22" in it })
    }

    @Test
    fun anUnreadableFileIsKeptAsideInsteadOfCrashing() = runTest {
        files.values["cameras.json"] = "[{\"id\":"

        assertEquals(emptyList(), dataSource.read().cameras)
        assertEquals("[{\"id\":", files.values["cameras.json.unreadable"])

        dataSource.write(listOf(camera("a", password = null)), emptyMap())
        assertEquals("a", dataSource.read().cameras.single().id)
    }

    @Test
    fun keepsTheStampsInTheSameFileAsTheCameras() = runTest {
        val stamps = mapOf("camera/a" to SyncStamp(5, "phone"), "camera/b" to SyncStamp(6, "tv", removed = true))

        dataSource.write(listOf(camera("a", password = null)), stamps)

        assertEquals(setOf("cameras.json"), files.values.keys)
        val restarted = CameraLocalDataSource(files, secrets, Json, Dispatchers.Unconfined).read()
        assertEquals(listOf("a"), restarted.cameras.map { it.id })
        assertEquals(stamps, restarted.stamps)
    }

    @Test
    fun readsTheStampsOlderVersionsKeptApartAndMovesThemIn() = runTest {
        val stamps = mapOf("camera/a" to SyncStamp(5, "phone"))
        files.values["cameras.json"] = Json.encodeToString(listOf(camera("a", password = null)))
        files.values["sync-stamps.json"] = Json.encodeToString(stamps)

        val read = dataSource.read()
        assertEquals(listOf("a"), read.cameras.map { it.id })
        assertEquals(stamps, read.stamps)

        dataSource.write(read.cameras, read.stamps)
        assertNull(files.values["sync-stamps.json"])
        assertEquals(stamps, CameraLocalDataSource(files, secrets, Json, Dispatchers.Unconfined).read().stamps)
    }

    @Test
    fun anOlderStampsFileLeftBesideTheCombinedOneGoes() = runTest {
        val stamps = mapOf("camera/a" to SyncStamp(5, "phone"))
        dataSource.write(listOf(camera("a", password = null)), stamps)
        // A crash between writing the combined file and deleting the older one.
        files.values["sync-stamps.json"] = Json.encodeToString(mapOf("camera/a" to SyncStamp(1, "tv")))

        assertEquals(stamps, CameraLocalDataSource(files, secrets, Json, Dispatchers.Unconfined).read().stamps)
        assertNull(files.values["sync-stamps.json"])
    }

    @Test
    fun anOlderListWithUnreadableStampsIsReadWithout() = runTest {
        files.values["cameras.json"] = Json.encodeToString(listOf(camera("a", password = null)))
        files.values["sync-stamps.json"] = "{not json"

        val read = dataSource.read()
        assertEquals(listOf("a"), read.cameras.map { it.id })
        assertEquals(emptyMap(), read.stamps)

        dataSource.write(read.cameras, read.stamps)
        assertNull(files.values["sync-stamps.json"])
    }

    @Test
    fun theOlderStampsOfAnUnreadableFileGoWithTheNextWrite() = runTest {
        val removed = mapOf("camera/b" to SyncStamp(5, "phone", removed = true))
        files.values["cameras.json"] = "{not json"
        files.values["sync-stamps.json"] = Json.encodeToString(removed)

        assertEquals(removed, dataSource.read().stamps)

        dataSource.write(emptyList(), removed)
        assertNull(files.values["sync-stamps.json"])
    }

    private fun camera(id: String, password: String?) = CameraEntity(
        id = id,
        name = id,
        protocol = CameraEntity.Protocol.Mjpeg,
        url = "http://cam/$id",
        username = "admin",
        password = password,
    )

    private class MapStore : KeyValueStore {
        val values = mutableMapOf<String, String>()
        override suspend fun read(key: String) = values[key]
        override suspend fun write(key: String, value: String) { values[key] = value }
        override suspend fun delete(key: String) { values.remove(key) }
    }

    private class MapSecrets : SecretStore {
        val values = mutableMapOf<String, String>()
        var readable = true
        override suspend fun lookUp(key: String) = if (readable) values[key]?.let(Secret::Found) ?: Secret.Missing else Secret.Unreadable
        override suspend fun write(key: String, value: String) { values[key] = value }
        override suspend fun delete(key: String) { values.remove(key) }
    }
}
