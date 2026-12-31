package io.github.tiper.vigil.data.repository

import io.github.tiper.vigil.data.platform.KeyValueStore
import io.github.tiper.vigil.data.platform.PictureStore
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.repository.MediaRepository
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json

@OptIn(ExperimentalTime::class, ExperimentalCoroutinesApi::class)
class DefaultMotionEventRepositoryTest {
    private val store = MapStore()
    private val pictures = MapPictures()
    private val media = Media()

    private fun repository() = DefaultMotionEventRepository(store, pictures, media, Json, UnconfinedTestDispatcher())

    private fun event(id: String, at: Long, jpeg: ByteArray? = byteArrayOf(1, 2), camera: String = "c") =
        MotionEvent(id, CameraId(camera), "Camera", Instant.fromEpochMilliseconds(at), jpeg)

    @Test
    fun eventsAndPicturesOutliveTheApp() = runTest {
        repository().add(event("a", 1_000))

        val next = repository()
        val event = next.observeEvents().first().single()

        assertEquals("a", event.id)
        assertEquals(true, event.hasPicture)
        assertNull(event.jpeg)
        assertContentEquals(byteArrayOf(1, 2), next.picture("a"))
    }

    @Test
    fun aClipStaysWithItsEvent() = runTest {
        repository().apply {
            add(event("a", 1_000))
            attachClip("a", "Front.mov")
        }
        val next = repository().observeEvents().first().single()
        assertEquals("Front.mov", next.clip)
        assertEquals(2, repository().picture("a")?.size)
    }

    @Test
    fun aClipForAnEventThatIsGoneIsRefused() = runTest {
        val repository = repository()
        repository.add(event("a", 1_000))
        repository.remove("a")

        assertEquals(false, repository.attachClip("a", "Front.mov"))
        assertEquals(emptyList(), repository.observeEvents().first())
    }

    @Test
    fun theOldestEventsGoWithTheirPictures() = runTest {
        val repository = repository()
        repeat(201) { repository.add(event("e$it", it.toLong())) }

        assertEquals(200, repository.observeEvents().first().size)
        assertEquals("e200", repository.observeEvents().first().first().id)
        assertNull(repository.picture("e0"))
        assertEquals(200, pictures.names().size)
    }

    @Test
    fun aBusyCameraLeavesAQuietOnesEvents() = runTest {
        val repository = repository()
        repository.add(event("quiet", 0, camera = "garden"))
        repeat(250) { repository.add(event("e$it", it + 1L)) }

        val kept = repository.observeEvents().first()
        assertEquals(200, kept.size)
        assertEquals(listOf("quiet", "e51"), kept.takeLast(2).map { it.id }.reversed())
    }

    @Test
    fun aClipGoesWhenItsEventRollsOff() = runTest {
        val repository = repository()
        repository.add(event("old", 0))
        repository.attachClip("old", "clip.mov")
        repeat(200) { repository.add(event("e$it", it + 1L)) }

        assertEquals(listOf("clip.mov"), media.deleted)
    }

    @Test
    fun removingSomeEventsLeavesTheOthers() = runTest {
        val repository = repository()
        repository.add(event("a", 1_000))
        repository.add(event("b", 2_000))

        val removed = repository.remove(setOf("a"))

        assertEquals(listOf("a"), removed.map { it.id })
        assertEquals(listOf("b"), repository.observeEvents().first().map { it.id })
        assertNull(repository.picture("a"))
        assertContentEquals(byteArrayOf(1, 2), repository.picture("b"))
    }

    @Test
    fun clearedEventsComeBackWithTheirPictures() = runTest {
        val repository = repository()
        repository.add(event("a", 1_000))
        repository.add(event("b", 2_000))

        val removed = repository.remove(setOf("a", "b"))
        assertEquals(emptyList(), repository.observeEvents().first())
        assertEquals(emptyList(), pictures.names())

        repository.add(event("c", 3_000))
        repository.restore(removed)

        assertEquals(listOf("c", "b", "a"), repository.observeEvents().first().map { it.id })
        assertContentEquals(byteArrayOf(1, 2), repository.picture("a"))
    }

    @Test
    fun anEventPutBackIntoAFullLogTakesTheOldestWithItsPictureAndClip() = runTest {
        val repository = repository()
        repository.add(event("old", 0))
        repository.attachClip("old", "old.mov")
        repository.add(event("undone", 1))
        val removed = repository.remove(setOf("undone"))
        repeat(199) { repository.add(event("e$it", it + 2L)) }

        repository.restore(removed)

        assertEquals(200, repository.observeEvents().first().size)
        assertEquals("undone", repository.observeEvents().first().last().id)
        assertEquals(listOf("old.mov"), media.deleted)
        assertNull(repository.picture("old"))
        assertEquals(200, pictures.names().size)
    }

    @Test
    fun countsWhatHappenedSinceTheLastLook() = runTest {
        val repository = repository()
        repository.add(event("a", 1_000))
        repository.add(event("b", 2_000))
        assertEquals(2, repository.observeUnseenCount().first())

        repository.markSeen()
        assertEquals(0, repository()
            .observeUnseenCount().first())

        repository.add(event("c", 3_000, jpeg = null))
        assertEquals(1, repository.observeUnseenCount().first())
    }

    @Test
    fun theUnseenCountIsToldOnlyWhenItChanges() = runTest {
        val repository = repository()
        repository.add(event("a", 1_000))
        val counts = mutableListOf<Int>()
        backgroundScope.launch { repository.observeUnseenCount().toList(counts) }
        runCurrent()

        repository.attachClip("a", "a.mp4")
        runCurrent()
        repository.add(event("b", 2_000))
        runCurrent()

        assertEquals(listOf(1, 2), counts)
    }

    @Test
    fun picturesWithoutAnEventAreThrownAway() = runTest {
        pictures.write("left-behind.jpg", byteArrayOf(9))

        repository().observeEvents().first()

        assertEquals(emptyList(), pictures.names())
    }

    @Test
    fun picturesWithoutAnEventGoOnceThePicturesCanBeListed() = runTest {
        pictures.write("left-behind.jpg", byteArrayOf(9))
        pictures.unlistable = true
        val repository = repository()

        // The log still shows while its pictures can't be listed.
        repository.add(event("a", 1_000))
        assertEquals(listOf("a"), repository.observeEvents().first().map { it.id })

        pictures.unlistable = false
        repository.observeEvents().first()
        assertEquals(listOf("a.jpg"), pictures.names())
    }

    @Test
    fun anEventStillComesInWhenThePictureOfOneRollingOffCannotBeDeleted() = runTest {
        val repository = repository()
        repeat(200) { repository.add(event("e$it", it.toLong())) }
        pictures.undeletable += "e0.jpg"

        repository.add(event("new", 1_000))
        pictures.undeletable.clear()

        assertEquals("new", repository.observeEvents().first().first().id)
        assertEquals(200, repository.observeEvents().first().size)
        // Tried again the next time the pictures are looked over.
        assertNull(repository.picture("e0"))
    }

    @Test
    fun anEventWhosePictureCannotBeDeletedStays() = runTest {
        val repository = repository()
        repository.add(event("a", 1_000))
        pictures.undeletable += "a.jpg"

        assertFails { repository.remove("a") }

        assertEquals(listOf("a"), repository.observeEvents().first().map { it.id })
        assertContentEquals(byteArrayOf(1, 2), repository.picture("a"))
    }

    @Test
    fun removingWhatIsAlreadyGoneWritesNothing() = runTest {
        val repository = repository()
        repository.add(event("a", 1_000))
        store.unwritable = true

        assertNull(repository.remove("gone"))
        assertEquals(emptyList(), repository.remove(setOf("gone", "also gone")))
    }

    @Test
    fun eventsWhosePicturesCannotBeDeletedStayAndTheOthersGo() = runTest {
        val repository = repository()
        repository.add(event("a", 1_000))
        repository.add(event("b", 2_000))
        repository.add(event("c", 3_000))
        pictures.undeletable += "b.jpg"

        val removed = repository.remove(setOf("a", "b", "c"))

        assertEquals(setOf("a", "c"), removed.mapTo(HashSet()) { it.id })
        assertEquals(listOf("b"), repository.observeEvents().first().map { it.id })
        assertContentEquals(byteArrayOf(1, 2), repository.picture("b"))
    }

    @Test
    fun eventsNoneOfWhosePicturesCanBeDeletedAllStay() = runTest {
        val repository = repository()
        repository.add(event("a", 1_000))
        repository.add(event("b", 2_000))
        pictures.undeletable += setOf("a.jpg", "b.jpg")

        assertFails { repository.remove(setOf("a", "b")) }

        assertEquals(listOf("b", "a"), repository.observeEvents().first().map { it.id })
    }

    @Test
    fun anEventWithoutAPictureLeavesThePicturesAlone() = runTest {
        val repository = repository()
        repository.add(event("a", 1_000, jpeg = null))
        // Deleting a picture that isn't there costs a look at all of them.
        pictures.undeletable += "a.jpg"

        assertEquals("a", repository.remove("a")?.id)
        assertEquals(emptyList(), repository.observeEvents().first())
    }

    @Test
    fun aPictureLeftBehindThatCannotBeDeletedIsNotLookedForAgainAndAgain() = runTest {
        pictures.write("stuck.jpg", byteArrayOf(9))
        pictures.undeletable += "stuck.jpg"
        val repository = repository()

        repeat(3) { repository.observeEvents().first() }

        assertEquals(1, pictures.listings)
    }

    /** Values in memory. Writing fails while [unwritable]. */
    private class MapStore : KeyValueStore {
        val values = HashMap<String, String>()
        var unwritable = false
        override suspend fun read(key: String) = values[key]
        override suspend fun write(key: String, value: String) {
            check(!unwritable) { "Can't write" }
            values[key] = value
        }

        override suspend fun delete(key: String) {
            values.remove(key)
        }
    }

    /** Pictures in memory. Listing them fails while [unlistable], and deleting one of [undeletable]. */
    private class MapPictures : PictureStore {
        val files = HashMap<String, ByteArray>()
        var unlistable = false
        val undeletable = mutableSetOf<String>()
        var listings = 0
        override fun read(name: String) = files[name]
        override fun write(name: String, jpeg: ByteArray) {
            files[name] = jpeg
        }

        override fun delete(name: String) {
            check(name !in undeletable) { "Can't delete $name" }
            files.remove(name)
        }

        override fun names() = files.keys.toList().also {
            listings++
            check(!unlistable) { "Can't list the pictures" }
        }
    }

    private class Media : MediaRepository {
        val deleted = mutableListOf<String>()
        override val isRecordingSupported = true
        override suspend fun saveSnapshot(cameraName: String, jpeg: ByteArray, orientation: PictureOrientation) = error("unused")
        override suspend fun startRecording(cameraName: String, orientation: PictureOrientation, at: kotlin.time.Instant?) = error("unused")
        override suspend fun playVideo(fileName: String) = false
        override suspend fun deleteVideo(fileName: String) { deleted += fileName }
    }
}
