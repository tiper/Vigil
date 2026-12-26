package io.github.tiper.vigil.data.local

import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.data.platform.Secret
import io.github.tiper.vigil.data.platform.SecretStore
import io.github.tiper.vigil.data.sync.SyncStamp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException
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

    @Test
    fun camerasThatCantBeSavedLeaveNoPasswords() = runTest {
        dataSource.write(listOf(camera("a", password = "x")), emptyMap())
        files.full = true

        assertFailsWith<IOException> { dataSource.write(listOf(camera("a", password = "x"), camera("b", password = "y"), camera("c", password = "z")), emptyMap()) }

        assertEquals(mapOf("camera.a.password" to "x"), secrets.values)
    }

    @Test
    fun anEditThatCantBeSavedKeepsThePassword() = runTest {
        dataSource.write(listOf(camera("a", password = "old")), emptyMap())
        files.full = true

        assertFailsWith<IOException> { dataSource.write(listOf(camera("a", password = "new").copy(url = "http://cam/new")), emptyMap()) }

        val kept = restarted().read().cameras.single()
        assertEquals("http://cam/a" to "old", kept.url to kept.password)
    }

    @Test
    fun aRemovalThatCantBeSavedKeepsThePassword() = runTest {
        val cameras = listOf(camera("a", password = "x"), camera("b", password = "y"))
        dataSource.write(cameras, emptyMap())
        files.full = true

        assertFailsWith<IOException> { dataSource.write(cameras.take(1), emptyMap()) }

        assertEquals(cameras, restarted().read().cameras)
    }

    @Test
    fun clearingAPasswordThatCantBeSavedKeepsIt() = runTest {
        val old = camera("a", password = "x")
        dataSource.write(listOf(old), emptyMap())
        files.full = true

        assertFailsWith<IOException> { dataSource.write(listOf(old.copy(url = "http://cam/new", password = null)), emptyMap()) }

        assertEquals(listOf(old), restarted().read().cameras)
    }

    @Test
    fun aClearedPasswordGoesBeforeTheListIsSaved() = runTest {
        val old = camera("a", password = "x")
        dataSource.write(listOf(old), emptyMap())
        secrets.changesLeft = 0

        // Saved with the password still there, it would come back after a restart, for the new address.
        assertFailsWith<IOException> { dataSource.write(listOf(old.copy(url = "http://cam/new", password = null)), emptyMap()) }

        assertEquals(listOf(old), restarted().read().cameras)
    }

    @Test
    fun aCancelledSaveIsUndoneAndStaysCancelled() = runTest {
        dataSource.write(listOf(camera("a", password = "old")), emptyMap())
        files.failure = CancellationException()
        files.full = true

        assertFailsWith<CancellationException> { dataSource.write(listOf(camera("a", password = "new")), emptyMap()) }

        assertEquals("old", restarted().read().cameras.single().password)
    }

    @Test
    fun theNextSavePutsRightWhatCouldNotBeUndone() = runTest {
        val cameras = listOf(camera("a", password = "old"))
        dataSource.write(cameras, emptyMap())
        files.full = true
        // Room for the new passwords, and then for nothing else.
        secrets.changesLeft = 2
        assertFailsWith<IOException> { dataSource.write(listOf(camera("a", password = "new"), camera("b", password = "y")), emptyMap()) }

        files.full = false
        secrets.changesLeft = Int.MAX_VALUE
        dataSource.write(cameras, emptyMap())

        assertEquals(mapOf("camera.a.password" to "old"), secrets.values)
    }

    @Test
    fun aSecondFailedSaveStillPutsBackTheFirstPassword() = runTest {
        val old = camera("a", password = "old")
        // Entering another, and clearing it.
        for (password in listOf("new", null)) {
            files.full = false
            dataSource.write(listOf(old), emptyMap())
            files.full = true
            secrets.changesLeft = 1
            assertFailsWith<IOException> { dataSource.write(listOf(old.copy(password = password)), emptyMap()) }

            secrets.changesLeft = Int.MAX_VALUE
            assertFailsWith<IOException> { dataSource.write(listOf(old.copy(name = "Renamed")), emptyMap()) }

            assertEquals(listOf(old), restarted().read().cameras, "after entering $password")
        }
    }

    @Test
    fun aRemovalThatCantBeSavedPutsBackWhatAnEarlierEditCouldNot() = runTest {
        val old = camera("a", password = null)
        dataSource.write(listOf(old), emptyMap())
        files.full = true
        secrets.changesLeft = 1
        assertFailsWith<IOException> { dataSource.write(listOf(old.copy(password = "new")), emptyMap()) }

        secrets.changesLeft = Int.MAX_VALUE
        assertFailsWith<IOException> { dataSource.write(emptyList(), emptyMap()) }

        assertEquals(listOf(old), restarted().read().cameras)
    }

    @Test
    fun aPasswordReadableOnlyLaterSurvivesAnEditItCantBeWrittenFor() = runTest {
        val (restarted, cameras) = readBeforeUnlocking()
        secrets.changesLeft = 0
        assertFailsWith<IOException> { restarted.write(cameras.map { it.copy(password = "new") }, emptyMap()) }

        secrets.changesLeft = Int.MAX_VALUE
        restarted.write(cameras + camera("b", password = null), emptyMap())

        assertEquals("x", secrets.values["camera.a.password"])
    }

    @Test
    fun aPasswordReadableOnlyLaterSurvivesAnEditTheListCantBeWrittenFor() = runTest {
        val (restarted, cameras) = readBeforeUnlocking()
        files.full = true
        assertFailsWith<IOException> { restarted.write(cameras.map { it.copy(password = "new") }, emptyMap()) }

        files.full = false
        restarted.write(cameras + camera("b", password = null), emptyMap())

        assertEquals("x", secrets.values["camera.a.password"])
    }

    @Test
    fun theNextSavePutsBackAPasswordTheListWasReadWithout() = runTest {
        val (restarted, cameras) = readBeforeUnlocking()
        files.full = true
        // Room for the new password, and none to put the old one back.
        secrets.changesLeft = 1
        assertFailsWith<IOException> { restarted.write(cameras.map { it.copy(password = "new") }, emptyMap()) }

        files.full = false
        secrets.changesLeft = Int.MAX_VALUE
        restarted.write(cameras + camera("b", password = null), emptyMap())

        assertEquals("x", secrets.values["camera.a.password"])
    }

    @Test
    fun aPasswordNoLongerReadableIsPutBackAfterAFailedEdit() = runTest {
        dataSource.write(listOf(camera("a", password = "old")), emptyMap())
        secrets.readable = false
        files.full = true

        assertFailsWith<IOException> { dataSource.write(listOf(camera("a", password = "new")), emptyMap()) }

        assertEquals("old", secrets.values["camera.a.password"])
    }

    @Test
    fun aPasswordEnteredWhereThereWasNoneGoesWithTheNextSave() = runTest {
        val cameras = listOf(camera("a", password = null))
        dataSource.write(cameras, emptyMap())
        files.full = true
        secrets.changesLeft = 1
        assertFailsWith<IOException> { dataSource.write(listOf(camera("a", password = "new")), emptyMap()) }

        files.full = false
        secrets.changesLeft = Int.MAX_VALUE
        dataSource.write(cameras, emptyMap())

        assertEquals(emptyMap(), secrets.values)
    }

    @Test
    fun aCameraRemovedAfterAMoveThatFailedTakesItsPassword() = runTest {
        dataSource.write(listOf(camera("a", password = "x")), emptyMap())
        val legacy = camera("b", password = "legacy")
        files.values["cameras.json"] = Json.encodeToString(listOf(camera("a", password = null), legacy))
        val restarted = restarted()
        files.full = true
        restarted.read()

        files.full = false
        restarted.write(listOf(legacy), emptyMap())

        assertEquals(mapOf("camera.b.password" to "legacy"), secrets.values)
    }

    @Test
    fun aRemovedPasswordThatCantBeDeletedGoesWithTheNextSave() = runTest {
        removeWithoutDeletingThePassword()

        dataSource.write(emptyList(), emptyMap())

        assertEquals(emptyMap(), secrets.values)
    }

    @Test
    fun aCameraAddedBackHasThePasswordItComesWith() = runTest {
        for (password in listOf("x", "new", null)) {
            removeWithoutDeletingThePassword()

            dataSource.write(listOf(camera("a", password)), emptyMap())

            assertEquals(password, restarted().read().cameras.single().password)
        }
    }

    @Test
    fun aCameraAddedBackHasItsPasswordWhenTheDeletionFailedTooLate() = runTest {
        removeWithoutDeletingThePassword()
        // It said it failed, and had deleted it.
        secrets.values.clear()

        dataSource.write(listOf(camera("a", password = "x")), emptyMap())

        assertEquals("x", restarted().read().cameras.single().password)
    }

    private suspend fun removeWithoutDeletingThePassword() {
        dataSource.write(listOf(camera("a", password = "x")), emptyMap())
        secrets.changesLeft = 0
        dataSource.write(emptyList(), emptyMap())
        secrets.changesLeft = Int.MAX_VALUE
        assertEquals("x", secrets.values["camera.a.password"])
    }

    /** What was read of a camera with the password "x" while the device wouldn't open it, which by now it does. */
    private suspend fun readBeforeUnlocking(): Pair<CameraLocalDataSource, List<CameraEntity>> {
        dataSource.write(listOf(camera("a", password = "x")), emptyMap())
        secrets.readable = false
        val restarted = restarted()
        val cameras = restarted.read().cameras
        secrets.readable = true
        return restarted to cameras
    }

    private fun restarted() = CameraLocalDataSource(files, secrets, Json, Dispatchers.Unconfined)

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
        var full = false
        var failure: Exception = IOException("No space left")
        override suspend fun read(key: String) = values[key]
        override suspend fun write(key: String, value: String) { if (full) throw failure else values[key] = value }
        override suspend fun delete(key: String) { values.remove(key) }
    }

    private class MapSecrets : SecretStore {
        val values = mutableMapOf<String, String>()
        var readable = true
        var changesLeft = Int.MAX_VALUE
        override suspend fun lookUp(key: String) = if (readable) values[key]?.let(Secret::Found) ?: Secret.Missing else Secret.Unreadable
        override suspend fun write(key: String, value: String) = change { values[key] = value }
        override suspend fun delete(key: String) = change { values.remove(key) }
        private fun change(block: () -> Unit) = if (changesLeft-- > 0) block() else throw IOException("No space left")
    }
}
