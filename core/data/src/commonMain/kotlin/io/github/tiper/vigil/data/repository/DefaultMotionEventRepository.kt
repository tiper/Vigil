package io.github.tiper.vigil.data.repository

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import io.github.tiper.vigil.data.platform.IoDispatcher
import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.data.platform.PictureStore
import io.github.tiper.vigil.domain.catching
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.Rotation
import io.github.tiper.vigil.domain.model.nameWithoutSignIn
import io.github.tiper.vigil.domain.repository.MediaRepository
import io.github.tiper.vigil.domain.repository.MotionEventRepository
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Keeps up to [CAPACITY] events on the device: the list in one small file, each picture in
 * its own. The list stays in memory, the pictures don't. Clips go when their event rolls off, or
 * they'd fill the device.
 */
@OptIn(ExperimentalTime::class)
@Inject
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
internal class DefaultMotionEventRepository(
    private val store: KeyValueStore,
    private val pictures: PictureStore,
    private val media: MediaRepository,
    private val json: Json,
    @IoDispatcher private val io: CoroutineDispatcher,
) : MotionEventRepository {
    private val events = MutableStateFlow<List<MotionEvent>>(emptyList())
    private val seenUntil = MutableStateFlow(Long.MIN_VALUE)
    private val mutex = Mutex()
    private var loaded = false

    /** Whether pictures may be left without their event, to throw away once they can be listed. */
    private var strays = true

    override fun observeEvents(): Flow<List<MotionEvent>> = flow {
        change {}
        emitAll(events)
    }

    override fun observeUnseenCount(): Flow<Int> = flow {
        change {}
        emitAll(combine(events, seenUntil) { events, seen -> events.count { it.at.toEpochMilliseconds() > seen } }.distinctUntilChanged())
    }

    override suspend fun picture(id: String): ByteArray? = withContext(io) { pictures.read(id.fileName) }

    override suspend fun add(event: MotionEvent) = change {
        event.jpeg?.let { pictures.write(event.id.fileName, it) }
        save(listOf(event.withoutPicture()) + events.value)
    }

    override suspend fun attachClip(id: String, fileName: String) = change {
        if (events.value.none { it.id == id }) return@change false
        save(events.value.map { if (it.id == id) it.copy(jpeg = null, clip = fileName) else it })
        true
    }

    override suspend fun remove(id: String): MotionEvent? = change {
        val event = events.value.firstOrNull { it.id == id } ?: return@change null
        event.withPictureDeleted().also { save(events.value - event) }
    }

    override suspend fun remove(ids: Set<String>): List<MotionEvent> = change {
        val tried = events.value.filter { it.id in ids }.map { catching { it.withPictureDeleted() } }
        val removed = tried.mapNotNull { it.getOrNull() }
        // Those whose pictures went leave the log, and the rest stay; it fails only if none could go.
        if (removed.isEmpty()) tried.firstOrNull { it.isFailure }?.getOrThrow()
        val gone = removed.mapTo(HashSet()) { it.id }
        save(events.value.filterNot { it.id in gone })
        removed
    }

    override suspend fun restore(events: List<MotionEvent>) = change {
        val known = this.events.value.mapTo(HashSet()) { it.id }
        val back = events.filter { it.id !in known }
        back.forEach { event -> event.jpeg?.let { pictures.write(event.id.fileName, it) } }
        save((this.events.value + back.map { it.withoutPicture() }).sortedByDescending { it.at })
    }

    override suspend fun markSeen() = change {
        val newest = events.value.firstOrNull()?.at?.toEpochMilliseconds() ?: return@change
        if (newest > seenUntil.value) {
            seenUntil.value = newest
            store.write(SEEN_KEY, newest.toString())
        }
    }

    /** Runs [block] on its own, once the log has been read. */
    private suspend fun <T> change(block: suspend () -> T): T = withContext(io) {
        mutex.withLock {
            if (!loaded) load()
            if (strays) strays = catching { throwAwayStrays() }.isFailure
            block()
        }
    }

    private suspend fun load() {
        loaded = true
        val saved = catching {
            store.read(LOG_KEY)?.let { json.decodeFromString(ListSerializer(EventEntity.serializer()), it) }
        }.getOrNull().orEmpty()
        events.value = saved.map { it.toDomain() }
        seenUntil.value = store.read(SEEN_KEY)?.toLongOrNull() ?: Long.MIN_VALUE
    }

    /** Pictures left behind if the app stopped between saving one and saving the log, or that couldn't be deleted. */
    private fun throwAwayStrays() {
        val known = events.value.mapTo(HashSet()) { it.id.fileName }
        // One that can't be deleted waits for the next time; listing them all again on each change would cost more.
        pictures.names().filter { it !in known }.forEach { catching { pictures.delete(it) } }
    }

    /** Keeps [CAPACITY] of [updated], which is newest first; the rest go with their pictures and clips. */
    private suspend fun save(updated: List<MotionEvent>) {
        val (kept, dropped) = fitting(updated)
        events.value = kept
        store.write(LOG_KEY, json.encodeToString(ListSerializer(EventEntity.serializer()), kept.map { it.toEntity() }))
        dropped.forEach {
            // The event is gone all the same; its picture goes once it can.
            if (it.hasPicture) catching { pictures.delete(it.id.fileName) }.onFailure { strays = true }
            it.clip?.let { clip -> media.deleteVideo(clip) }
        }
    }

    /** Makes room out of the camera with the most events, or one that sees cars all day would leave none of a quiet one's. */
    private fun fitting(events: List<MotionEvent>): Pair<List<MotionEvent>, List<MotionEvent>> {
        if (events.size <= CAPACITY) return events to emptyList()
        val kept = events.toMutableList()
        val dropped = mutableListOf<MotionEvent>()
        while (kept.size > CAPACITY) {
            val busiest = kept.groupingBy { it.cameraId }.eachCount().maxBy { it.value }.key
            dropped += kept.removeAt(kept.indexOfLast { it.cameraId == busiest })
        }
        return kept to dropped
    }

    private fun MotionEvent.withPicture() = copy(jpeg = pictures.read(id.fileName))

    /** With its picture, which is then deleted. Deleting one that was never there would cost a look at them all. */
    private fun MotionEvent.withPictureDeleted() = withPicture().also { if (hasPicture) pictures.delete(id.fileName) }

    private fun MotionEvent.withoutPicture() = copy(jpeg = null)

    private fun MotionEvent.copy(jpeg: ByteArray?, clip: String? = this.clip) = MotionEvent(id, cameraId, cameraName, at, jpeg, orientation, hasPicture, detection, clip)

    private val String.fileName get() = "$this.jpg"

    private fun MotionEvent.toEntity() =
        EventEntity(id, cameraId.value, cameraName, at.toEpochMilliseconds(), hasPicture, orientation.rotation.name, orientation.mirrored, detection, clip)

    private fun EventEntity.toDomain() = MotionEvent(
        id,
        CameraId(cameraId),
        nameWithoutSignIn(cameraName),
        Instant.fromEpochMilliseconds(at),
        jpeg = null,
        PictureOrientation(Rotation.entries.firstOrNull { it.name == rotation } ?: Rotation.None, mirrored),
        hasPicture,
        detection,
        clip,
    )

    @Serializable
    private data class EventEntity(
        val id: String,
        val cameraId: String,
        val cameraName: String,
        val at: Long,
        val hasPicture: Boolean,
        val rotation: String,
        val mirrored: Boolean,
        val detection: Detection = Detection.Motion,
        val clip: String? = null,
    )

    private companion object {
        const val CAPACITY = MotionEventRepository.CAPACITY
        const val LOG_KEY = "motion-events.json"
        const val SEEN_KEY = "motion-events-seen"
    }
}
