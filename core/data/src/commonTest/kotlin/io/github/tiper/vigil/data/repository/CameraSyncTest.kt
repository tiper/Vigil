package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.local.CameraEntity
import io.github.tiper.vigil.data.local.CameraLocalDataSource
import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.data.platform.PlainSecretStore
import io.github.tiper.vigil.data.sync.CameraRecords
import io.github.tiper.vigil.data.sync.SyncLocalDataSource
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.usecase.AnnounceDeviceCameraUseCase
import io.github.tiper.vigil.sync.SyncRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

class CameraSyncTest {
    private class Files : KeyValueStore {
        private val files = HashMap<String, String>()

        override suspend fun read(key: String) = files[key]

        override suspend fun write(key: String, value: String) {
            files[key] = value
        }

        override suspend fun delete(key: String) {
            files -= key
        }
    }

    private val files = Files()
    private val cameras = CameraLocalDataSource(files, PlainSecretStore(files), Json, Dispatchers.Unconfined)
    private val sync = SyncLocalDataSource(files, PlainSecretStore(files), Json, Dispatchers.Unconfined)
    private val repository = DefaultCameraRepository(cameras, sync, CameraRecords(Json))

    private fun camera(id: String, url: String, name: String = "Garage") =
        CameraEntity(id = id, name = name, protocol = CameraEntity.Protocol.Rtsp, url = url)

    private fun record(camera: CameraEntity, device: String) = SyncRecord("camera/${camera.id}", 10, device, Json.encodeToString(camera))

    @Test
    fun theSameCameraFromTwoDevicesIsKeptOnce() = runTest {
        repository.apply(
            listOf(
                record(camera(SECOND, "rtsp://10.0.0.5/live"), "phone"),
                record(camera(FIRST, "rtsp://admin:secret@10.0.0.5/live/"), "desktop"),
            ),
        )

        assertEquals(listOf(FIRST), repository.observeCameras().first().map { it.id.value })
        // The other copy goes from every device, as this one's change.
        val removal = repository.records.first().getValue("camera/$SECOND")
        assertTrue(removal.removed)
        assertEquals(sync.identity().id, removal.deviceId)
        assertTrue(removal.updatedAt > 10)
    }

    @Test
    fun copiesAlreadyHereGoAtTheNextSync() = runTest {
        cameras.write(listOf(camera("b", "rtsp://10.0.0.5/live"), camera("a", "rtsp://10.0.0.5/live")), emptyMap())

        repository.apply(emptyList())

        assertEquals(listOf("a"), repository.observeCameras().first().map { it.id.value })
    }

    @Test
    fun camerasAtTheSameAddressWithOtherNamesStay() = runTest {
        // Two houses, each with a camera on its maker's default address.
        repository.apply(
            listOf(
                record(camera(FIRST, "rtsp://192.0.2.64/Streaming/Channels/101", "Home"), "phone"),
                record(camera(SECOND, "rtsp://192.0.2.64/Streaming/Channels/101", "Beach house"), "desktop"),
            ),
        )

        assertEquals(listOf(FIRST, SECOND), repository.observeCameras().first().map { it.id.value }.sorted())
        assertEquals(emptyList(), repository.records.first().values.filter { it.removed }.map { it.key })
    }

    @Test
    fun aCopyIsKnownWhateverTheCaseAndSpacesAroundItsName() = runTest {
        repository.apply(
            listOf(
                record(camera(FIRST, "rtsp://192.0.2.5/live", "Front door"), "phone"),
                record(camera(SECOND, "rtsp://192.0.2.5/live", " front door "), "desktop"),
            ),
        )

        assertEquals(listOf(FIRST), repository.observeCameras().first().map { it.id.value })
    }

    @Test
    fun aCopyIsKnownWhenALetterInItsNameHasTwoSmallForms() = runTest {
        repository.apply(
            listOf(
                record(camera(FIRST, "rtsp://192.0.2.5/live", "ΟΣ"), "phone"),
                record(camera(SECOND, "rtsp://192.0.2.5/live", "οσ"), "desktop"),
            ),
        )

        assertEquals(listOf(FIRST), repository.observeCameras().first().map { it.id.value })
    }

    @Test
    fun aCopyIsKnownWhenALetterInItsNameHasTwoCapitalForms() = runTest {
        repository.apply(
            listOf(
                record(camera(FIRST, "rtsp://192.0.2.5/live", "Straße"), "phone"),
                record(camera(SECOND, "rtsp://192.0.2.5/live", "STRAẞE"), "desktop"),
                record(camera(THIRD, "rtsp://192.0.2.5/live", "STRASSE"), "tablet"),
            ),
        )

        assertEquals(listOf(FIRST), repository.observeCameras().first().map { it.id.value })
    }

    @Test
    fun aCopyIsKnownByTheNameItWillBeKeptUnder() = runTest {
        repository.apply(
            listOf(
                record(camera(FIRST, "rtsp://192.0.2.5/live", "rtsp://192.0.2.5/live"), "phone"),
                record(camera(SECOND, "rtsp://192.0.2.5/live", "192.0.2.5"), "desktop"),
            ),
        )

        assertEquals(listOf(FIRST), repository.observeCameras().first().map { it.id.value })
    }

    @Test
    fun differentStreamsOfOneCameraStay() = runTest {
        repository.apply(
            listOf(
                record(camera(FIRST, "rtsp://10.0.0.5/main"), "phone"),
                record(camera(SECOND, "rtsp://10.0.0.5/sub"), "phone"),
            ),
        )

        assertEquals(listOf(FIRST, SECOND), repository.observeCameras().first().map { it.id.value }.sorted())
    }

    @Test
    fun camerasAtDifferentHostsStayWhateverTheirAddressesHold() = runTest {
        for (rest in listOf("/x.cgi?user=admin&pwd=p@ss", "?user=admin&pwd=p@ss", "?admin:p@ss", "/live@home")) {
            cameras.write(listOf(camera(FIRST, "http://192.0.2.5$rest"), camera(SECOND, "http://192.0.2.6$rest")), emptyMap())
            val repository = DefaultCameraRepository(cameras, sync, CameraRecords(Json))

            repository.apply(emptyList())

            assertEquals(emptyList(), repository.records.first().values.filter { it.removed }.map { it.key }, rest)
            assertEquals(listOf(FIRST, SECOND), repository.observeCameras().first().map { it.id.value }, rest)
        }
    }

    @Test
    fun aQueryIsComparedWithItsCase() = runTest {
        repository.apply(
            listOf(
                record(camera(FIRST, "http://192.0.2.5?channel=a"), "phone"),
                record(camera(SECOND, "http://192.0.2.5?channel=A"), "phone"),
            ),
        )

        assertEquals(listOf(FIRST, SECOND), repository.observeCameras().first().map { it.id.value }.sorted())
    }

    @Test
    fun aSlashThatEndsAQueryCounts() = runTest {
        repository.apply(
            listOf(
                record(camera(FIRST, "http://192.0.2.5/x?channel=a"), "phone"),
                record(camera(SECOND, "http://192.0.2.5/x?channel=a/"), "phone"),
            ),
        )

        assertEquals(listOf(FIRST, SECOND), repository.observeCameras().first().map { it.id.value }.sorted())
    }

    @Test
    fun aPathsClosingSlashDoesntCountBeforeAQuery() = runTest {
        repository.apply(
            listOf(
                record(camera(FIRST, "http://192.0.2.5/x?channel=a"), "phone"),
                record(camera(SECOND, "http://192.0.2.5/x/?channel=a"), "phone"),
            ),
        )

        assertEquals(listOf(FIRST), repository.observeCameras().first().map { it.id.value })
    }

    @Test
    fun aCopyIsKnownWhateverItsSignInAndItsHostsCase() = runTest {
        repository.apply(
            listOf(
                record(camera(FIRST, "rtsp://admin:p@ss@Garage.local/live"), "phone"),
                record(camera(SECOND, "RTSP://garage.local/live/"), "desktop"),
            ),
        )

        assertEquals(listOf(FIRST), repository.observeCameras().first().map { it.id.value })
    }

    @Test
    fun ignoresCamerasWithIdsVigilDoesntMake() = runTest {
        // One is a copy of the good camera, and sorts before it: it mustn't take its place.
        val others = listOf("../evil", "garage", "$FIRST/../x", "", SECOND.uppercase())
            .mapIndexed { index, id -> camera(id, "rtsp://192.0.2.${index + 5}/live").copy(password = "secret") }

        repository.apply(others.map { record(it, "phone") } + record(camera(FIRST, "rtsp://192.0.2.5/live"), "phone"))

        assertEquals(listOf(FIRST), repository.observeCameras().first().map { it.id.value })
        assertEquals(setOf("camera/$FIRST", "order"), repository.records.first().keys)
    }

    @Test
    fun aRemovalStillTakesACameraWithAnotherId() = runTest {
        cameras.write(listOf(camera("garage", "rtsp://192.0.2.5/live")), emptyMap())

        repository.apply(listOf(SyncRecord("camera/garage", 10, "phone", null)))

        assertEquals(emptyList(), repository.observeCameras().first())
    }

    @Test
    fun aRecordThatCantBeReadKeepsTheStampHere() = runTest {
        cameras.write(listOf(camera("a", "rtsp://10.0.0.5/live")), emptyMap())
        val future = """{"id":"a","name":"Garage","protocol":"Webrtc","url":"rtsp://10.0.0.5/live"}"""

        repository.apply(listOf(SyncRecord("camera/a", 10, "phone", future), SyncRecord("order", 10, "phone", "not a list")))

        // The old value must not go out as the newer one, or a third device would refuse the real one.
        val records = repository.records.first()
        assertEquals(0, records.getValue("camera/a").updatedAt)
        assertEquals(0, records.getValue("order").updatedAt)
        assertEquals("rtsp://10.0.0.5/live", repository.observeCameras().first().single().source.url)
    }

    @Test
    fun aDeviceBeingACameraShowsOnPairedDevicesAndGoesWhenItStops() = runTest {
        val device = DefaultDeviceCameraRepository(files, PlainSecretStore(files), Json, { ByteArray(it) { 7 } }, Dispatchers.Unconfined)
        val announce = AnnounceDeviceCameraUseCase(device, repository)
        val otherFiles = Files()
        val paired = DefaultCameraRepository(
            CameraLocalDataSource(otherFiles, PlainSecretStore(otherFiles), Json, Dispatchers.Unconfined),
            SyncLocalDataSource(otherFiles, PlainSecretStore(otherFiles), Json, Dispatchers.Unconfined),
            CameraRecords(Json),
        )

        announce("rtsp://192.168.1.20:8554/camera", "rtsp://192.168.1.20:8555/camera", "Old phone")
        paired.apply(repository.records.first().values.toList())

        val seen = paired.observeCameras().first().single()
        assertEquals("Old phone", seen.name)
        assertEquals(StreamSource.Rtsp("rtsp://192.168.1.20:8554/camera"), seen.source)
        assertEquals(device.observeSettings().first().credentials, seen.credentials)

        // On another network: paired devices follow, with nobody typing an address.
        announce("rtsp://10.0.0.7:8554/camera", "rtsp://10.0.0.7:8555/camera", "Old phone")
        paired.apply(repository.records.first().values.toList())
        assertEquals("rtsp://10.0.0.7:8554/camera", paired.observeCameras().first().single().source.url)

        announce.withdraw()
        paired.apply(repository.records.first().values.toList())
        assertEquals(emptyList(), paired.observeCameras().first())
    }
}

private const val FIRST = "3f1c2a9e-7b4d-4e8a-9c61-2d5f0b8e4a17"
private const val SECOND = "8b0e6f42-15c3-4d9a-a7e8-61f2c4b9d035"
private const val THIRD = "c6d29a17-4e80-4b3f-9a52-0f7e1b8c3d64"
