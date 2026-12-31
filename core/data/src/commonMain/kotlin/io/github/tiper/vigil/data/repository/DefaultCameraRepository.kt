package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import dev.zacsweers.metro.binding
import io.github.tiper.vigil.data.local.CameraEntity
import io.github.tiper.vigil.data.local.CameraLocalDataSource
import io.github.tiper.vigil.data.local.toDomain
import io.github.tiper.vigil.data.local.toEntity
import io.github.tiper.vigil.data.local.withCredentialsOutOfUrls
import io.github.tiper.vigil.data.sync.CameraRecords
import io.github.tiper.vigil.data.sync.SyncLocalDataSource
import io.github.tiper.vigil.data.sync.SyncStamp
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.repository.CameraRepository
import io.github.tiper.vigil.sync.SyncRecord
import io.github.tiper.vigil.sync.SyncRecords
import io.github.tiper.vigil.sync.SyncStore
import kotlin.time.Clock
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class, binding = binding<CameraRepository>())
@ContributesBinding(AppScope::class, binding = binding<SyncStore>())
internal class DefaultCameraRepository(
    private val localDataSource: CameraLocalDataSource,
    private val syncDataSource: SyncLocalDataSource,
    private val cameraRecords: CameraRecords,
) : CameraRepository, SyncStore {
    /** The cameras with their sync stamps, always changed together so a record never goes out with another's stamp. */
    inner class Snapshot(val cameras: List<Camera>, val stamps: Map<String, SyncStamp>, val deviceId: String) {
        val records: Map<String, SyncRecord> by lazy { cameraRecords.records(cameras.map { it.toEntity() }, stamps, deviceId) }
    }

    private val mutex = Mutex()

    /** In-memory cache of the files; `null` until first loaded. */
    private val cache = MutableStateFlow<Snapshot?>(null)

    override fun observeCameras(): Flow<List<Camera>> =
        snapshots().map { it.cameras }.distinctUntilChanged()

    override fun observeCamera(id: CameraId): Flow<Camera?> =
        observeCameras().map { cameras -> cameras.firstOrNull { it.id == id } }.distinctUntilChanged()

    override suspend fun save(camera: Camera) = saveAll(listOf(camera))

    override suspend fun saveAll(cameras: List<Camera>) = mutate { current ->
        // A camera already here keeps its place; new ones go at the end.
        val result = current.associateByTo(mutableMapOf()) { it.id }
        for (camera in cameras) result[camera.id] = camera.toEntity().toDomain()
        result.values.toList()
    }

    override suspend fun delete(id: CameraId) = mutate { cameras -> cameras.filterNot { it.id == id } }

    override suspend fun reorder(ids: List<CameraId>) = mutate { cameras ->
        val byId = cameras.associateBy { it.id }
        val ordered = ids.distinct().mapNotNull { byId[it] }
        ordered + cameras.filterNot { it.id in ids }
    }

    private fun snapshots(): Flow<Snapshot> = cache.onStart { ensureLoaded() }.filterNotNull()

    override val records: Flow<Map<String, SyncRecord>> get() = snapshots().map { it.records }

    /**
     * Takes the [records] from another device that are newer than what's here, and removes the
     * copies of a camera that more than one device had added, from every device.
     */
    override suspend fun apply(records: List<SyncRecord>) = mutex.withLock {
        val snapshot = loadLocked()
        val newer = SyncRecords.newer(snapshot.records, records)
        val applied = cameraRecords.apply(snapshot.cameras.map { it.toEntity() }, newer)
        // Copies are found by what will be kept, names cleaned of sign-ins included.
        val cameras = applied.cameras.map { it.withCredentialsOutOfUrls() }
        val copies = cameraRecords.copies(cameras)
        // Only what was applied takes the peer's stamp, or the old value would go out as the newer one.
        val taken = newer.filter { it.key in applied.keys }
        if (taken.isEmpty() && copies.isEmpty()) return@withLock
        val entities = cameras.filterNot { it.id in copies }
        val stamps = snapshot.stamps + taken.associate { it.key to SyncStamp(it.updatedAt, it.deviceId, it.removed) }
        val now = SyncRecords.stamp(Clock.System.now().toEpochMilliseconds(), stamps.values.map { it.updatedAt })
        val removed = copies.associate { cameraRecords.key(it) to SyncStamp(now, snapshot.deviceId, removed = true) }
        write(Snapshot(entities.map { it.toDomain() }, stamps + removed, snapshot.deviceId), entities)
    }

    private suspend fun ensureLoaded(): Snapshot = mutex.withLock { loadLocked() }

    private suspend fun loadLocked(): Snapshot = cache.value ?: localDataSource.read().let { stored ->
        Snapshot(stored.cameras.map { it.toDomain() }, stored.stamps, syncDataSource.identity().id)
    }.also { cache.value = it }

    private suspend fun mutate(transform: (List<Camera>) -> List<Camera>) = mutex.withLock {
        val snapshot = loadLocked()
        val updated = transform(snapshot.cameras)
        val entities = updated.map { it.toEntity() }
        // Stamp what this edit changed, so it wins over what other devices hold.
        val changed = cameraRecords.changed(snapshot.cameras.map { it.toEntity() }, entities)
        // Nothing to write, and nothing to tell other devices.
        if (changed.isEmpty()) return@withLock
        val now = SyncRecords.stamp(Clock.System.now().toEpochMilliseconds(), snapshot.stamps.values.map { it.updatedAt })
        val stamps = snapshot.stamps + changed.mapValues { (_, removed) -> SyncStamp(now, snapshot.deviceId, removed) }
        write(Snapshot(updated, stamps, snapshot.deviceId), entities)
    }

    /** Not cancelled halfway, as by leaving the screen: the files would then hold what the cache doesn't. */
    private suspend fun write(snapshot: Snapshot, entities: List<CameraEntity>) = withContext(NonCancellable) {
        localDataSource.write(entities, snapshot.stamps)
        cache.value = snapshot
    }
}
