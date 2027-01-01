package io.github.tiper.vigil.data.footage

import io.github.tiper.vigil.data.StorageLocation
import io.github.tiper.vigil.data.media.MediaLibrary
import io.github.tiper.vigil.data.repository.DefaultFootageRepository
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageItem
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.domain.repository.FootageWriter
import io.github.tiper.vigil.domain.repository.UnsavedRecordingRepository
import io.github.tiper.vigil.domain.usecase.DeleteFootageUseCase
import io.github.tiper.vigil.domain.usecase.ObserveFootageUseCase
import io.github.tiper.vigil.video.VideoFrame
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.io.RawSink
import org.junit.Assume.assumeFalse

@OptIn(ExperimentalTime::class)
class DefaultFootageRepositoryTest {
    private val root: File = Files.createTempDirectory("vigil-footage").toFile()
    private val camera = CameraId("front/door")
    private val start = Instant.fromEpochMilliseconds(1_800_000_000_000)

    private fun repository() = DefaultFootageRepository(StorageLocation(root.path), Library, Dispatchers.Unconfined)

    private fun frame(at: Int) = FootageItem.Video(at.milliseconds, VideoFrame(listOf(ByteArray(100)), at * 90L, isKeyframe = at % 2_000 == 0))

    private fun files() = root.walk().filter { it.isFile }.map { it.name }.toList()

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    @Test
    fun aSegmentIsListedWhileItRecordsAndOnceItIsDone() = runTest {
        val footage = repository()
        val writer = footage.record(camera, start)
        writer.add(frame(0))
        assertEquals(listOf(start), footage.observeSegments().first().map { it.start }, "listed from its first piece")
        assertTrue(footage.observeSegments().first().single().isRecording)

        writer.add(frame(1_000))
        writer.add(frame(2_500))
        writer.close()

        val segment = footage.observeSegments().first().single()
        assertFalse(segment.isRecording)
        assertEquals(camera, segment.cameraId)
        assertEquals(2_500.milliseconds, segment.duration)
        assertEquals(root.walk().first { it.isFile }.length(), segment.bytes)
        assertEquals(listOf("1800000000000-2500.vigil"), files())
    }

    @Test
    fun segmentsStayInOrderOfStartAsSeveralCamerasRecord() = runTest {
        val footage = repository()
        val garage = CameraId("garage")
        val earlier = footage.record(garage, start - 10.seconds)
        earlier.add(frame(0))
        earlier.close()
        val front = footage.record(camera, start + 1.seconds)
        val back = footage.record(garage, start)
        val side = footage.record(CameraId("side"), start)
        front.add(frame(0))
        back.add(frame(0))
        side.add(frame(0))
        back.add(frame(1_500))
        front.add(frame(2_000))

        val segments = footage.observeSegments().first()
        assertEquals(listOf(garage to -10_000L, garage to 0L, CameraId("side") to 0L, camera to 1_000L), segments.map { it.cameraId to (it.start - start).inWholeMilliseconds })
        assertEquals(listOf(0L, 1_500L, 0L, 2_000L), segments.map { it.duration.inWholeMilliseconds })
    }

    @Test
    fun footageIsStillThereTheNextTime() = runTest {
        repository().run {
            record(camera, start).apply { add(frame(0)); add(frame(900)); close() }
            record(CameraId("back"), start + 5.seconds).apply { add(frame(0)); close() }
        }

        val segments = repository().observeSegments().first()

        assertEquals(listOf(camera, CameraId("back")), segments.map { it.cameraId })
        assertEquals(900.milliseconds, segments.first().duration)
    }

    @Test
    fun aSegmentLeftUnfinishedIsFinishedTheNextTime() = runTest {
        repository().record(camera, start).apply { add(frame(0)); add(frame(600)) }
        // Nothing was closed: the process died. Whatever reached the disk is the segment.
        assertEquals(listOf("1800000000000.part"), files())

        val segments = repository().observeSegments().first()

        assertEquals(0.milliseconds, segments.single().duration, "only the first piece had been flushed")
        assertFalse(segments.single().isRecording)
        assertEquals(listOf("1800000000000-0.vigil"), files())
    }

    @Test
    fun aSegmentWithNothingInItLeavesNoFile() = runTest {
        val footage = repository()
        footage.record(camera, start).close()
        assertEquals(emptyList(), footage.observeSegments().first())
        assertEquals(emptyList(), files())
    }

    @Test
    fun readsASegmentFromTheKeyframeBeforeAMoment() = runTest {
        val footage = repository()
        footage.record(camera, start).apply {
            listOf(0, 500, 2_000, 2_500, 4_000, 4_500).forEach { add(frame(it)) }
            close()
        }
        val segment = footage.observeSegments().first().single()

        assertEquals(listOf(0, 500, 2_000, 2_500, 4_000, 4_500), footage.read(segment).toList().map { it.at.inWholeMilliseconds.toInt() })
        assertEquals(listOf(2_000, 2_500, 4_000, 4_500), footage.read(segment, 2_700.milliseconds).toList().map { it.at.inWholeMilliseconds.toInt() })
        assertEquals(listOf(4_000, 4_500), footage.read(segment, 60.seconds).toList().map { it.at.inWholeMilliseconds.toInt() })
    }

    @Test
    fun aSegmentBeingRecordedIsSoughtInUpToWhatIsOnDisk() = runTest {
        val footage = repository()
        val writer = footage.record(camera, start)
        // Flushed at the first piece and once a second has gone by: 4 100 isn't on disk yet.
        listOf(0, 500, 2_000, 2_500, 4_000, 4_100).forEach { writer.add(frame(it)) }
        val segment = footage.observeSegments().first().single()

        assertEquals(listOf(2_000, 2_500, 4_000), footage.read(segment, 2_700.milliseconds).toList().map { it.at.inWholeMilliseconds.toInt() })
        assertEquals(listOf(4_000), footage.read(segment, 60.seconds).toList().map { it.at.inWholeMilliseconds.toInt() })
        writer.close()
    }

    @Test
    fun aFollowedSegmentGoesOnAsItIsWrittenAndEndsOnceItIsFinished() = runTest {
        val footage = repository()
        val writer = footage.record(camera, start)
        writer.add(frame(0))
        val segment = footage.observeSegments().first().single()
        val read = mutableListOf<Int>()
        val reading = launch { footage.read(segment, follow = true).collect { read += it.at.inWholeMilliseconds.toInt() } }
        runCurrent()
        assertEquals(listOf(0), read)
        assertTrue(reading.isActive, "waits for more")

        listOf(500, 1_000, 1_500).forEach { writer.add(frame(it)) }
        runCurrent()
        assertEquals(listOf(0, 500, 1_000, 1_500), read)
        assertTrue(reading.isActive)

        writer.close()
        runCurrent()
        assertEquals(listOf(0, 500, 1_000, 1_500), read)
        assertTrue(reading.isCompleted, "ends with the segment")
    }

    @Test
    fun aFollowedSegmentGivesEachPieceAsItIsWritten() = runTest {
        val footage = repository()
        val writer = footage.record(camera, start)
        writer.add(frame(0))
        val readAt = mutableListOf<Pair<Int, Long>>()
        val reading = launch {
            footage.read(footage.observeSegments().first().single(), follow = true).collect { readAt += it.at.inWholeMilliseconds.toInt() to currentTime }
        }
        runCurrent()
        // As a camera sends them, well within the second between flushes.
        for (at in 100..500 step 100) {
            delay(100)
            writer.add(frame(at))
            runCurrent()
        }

        assertEquals((0..500 step 100).map { it to it.toLong() }, readAt, "none held back")
        writer.close()
        runCurrent()
        assertTrue(reading.isCompleted)
    }

    @Test
    fun aFollowedSegmentIsReadOnlyAsFarAsItIsSurelyWritten() = runTest {
        val footage = repository()
        val writer = footage.record(camera, start)
        writer.add(frame(0))
        // Too big for the file's buffer, so part of it reaches the disk before it's flushed.
        writer.add(FootageItem.Video(500.milliseconds, VideoFrame(listOf(ByteArray(20_000)), 45_000, isKeyframe = false)))
        assertTrue(root.walk().first { it.isFile }.length() > 8_192, "part of it is on disk")
        val read = mutableListOf<FootageItem>()
        val reading = launch { footage.read(footage.observeSegments().first().single(), follow = true).collect { read += it } }
        runCurrent()
        assertEquals(listOf(0), read.map { it.at.inWholeMilliseconds.toInt() })

        writer.close()
        runCurrent()
        assertEquals(listOf(0, 500), read.map { it.at.inWholeMilliseconds.toInt() })
        assertEquals(20_000, (read.last() as FootageItem.Video).frame.nals.single().size, "given whole")
        assertTrue(reading.isCompleted)
    }

    @Test
    fun aDamagedFollowedSegmentEndsRatherThanWaitingForMore() = runTest {
        val footage = repository()
        val writer = footage.record(camera, start)
        writer.add(frame(0))
        // The first piece's length, past its kind and time.
        RandomAccessFile(root.walk().first { it.isFile }, "rw").use { it.seek(FootageFile.HEADER_BYTES + 5); it.writeInt(Int.MAX_VALUE) }
        val reading = async { runCatching { footage.read(footage.observeSegments().first().single(), follow = true).toList() } }
        runCurrent()
        assertTrue(reading.isCompleted, "doesn't wait")
        assertIs<IOException>(reading.await().exceptionOrNull())
        writer.close()
    }

    @Test
    fun aSegmentClosedFromSomethingAlreadyCancelledIsStillFinished() = runTest {
        val footage = repository()
        val writer = footage.record(camera, start)
        // Flushed at 0 and 2 000: the keyframe at 2 500 is still only in the writer's buffer.
        listOf(0, 2_000).forEach { writer.add(frame(it)) }
        writer.add(FootageItem.Video(2_500.milliseconds, VideoFrame(listOf(ByteArray(100)), 2_500 * 90L, isKeyframe = true)))
        val reading = launch { footage.read(footage.observeSegments().first().single(), follow = true).collect {} }
        runCurrent()
        launch {
            coroutineContext.job.cancel()
            writer.close()
        }
        runCurrent()
        assertTrue(reading.isCompleted, "doesn't wait for good")

        // Listed as finished. Not by its file's name: where an open file can't be renamed, as on Windows, it keeps .part until the next start.
        val segment = footage.observeSegments().first().single()
        assertEquals(2_500.milliseconds, segment.duration)
        assertEquals(listOf(2_500), footage.read(segment, 60.seconds).toList().map { it.at.inWholeMilliseconds.toInt() })
    }

    @Test
    fun aFollowedSegmentStopsWaitingOnceItIsNoLongerWanted() = runTest {
        val footage = repository()
        val writer = footage.record(camera, start)
        writer.add(frame(0))
        val reading = launch { footage.read(footage.observeSegments().first().single(), follow = true).collect {} }
        runCurrent()
        reading.cancel()
        runCurrent()
        assertTrue(reading.isCompleted)
        writer.close()
    }

    @Test
    fun aSegmentCanBePlayedWhileItRecords() = runTest {
        val footage = repository()
        val writer = footage.record(camera, start)
        writer.add(frame(0))
        val segment = footage.observeSegments().first().single()
        assertEquals(1, footage.read(segment).toList().size)
        writer.close()
    }

    @Test
    fun aFolderThatCannotBeReadIsNotTakenForAnEmptyOneAndIsReadOnceItCan() = runTest {
        val footage = repository()
        val folder = root.resolve("footage")
        // A file where the folder should be can't be listed, on any system.
        folder.writeText("in the way")
        assertTrue(ObserveFootageUseCase(footage)(camera).first().isUnreadable)

        folder.delete()
        assertFalse(ObserveFootageUseCase(footage)(camera).first().isUnreadable)
    }

    @Test
    fun aFolderWithoutPermissionToReadItIsNotTakenForAnEmptyOne() = runTest {
        repository().record(camera, start).apply { add(frame(0)) }.close()
        val footage = root.resolve("footage")
        // Both the folder of all footage and the camera's own.
        for (folder in listOf(footage, footage.listFiles()!!.single())) {
            unreadable(folder) { assertTrue(ObserveFootageUseCase(repository())(camera).first().isUnreadable, "$folder") }
            assertEquals(1, repository().observeSegments().first().size)
        }
    }

    /** Takes reading [folder] away while [block] runs, skipping the test where that can't be done. */
    private inline fun unreadable(folder: File, block: () -> Unit) {
        folder.setReadable(false)
        try {
            // Root reads it all the same, and Windows doesn't take reading away this way.
            assumeFalse("The folder can still be read", folder.list() != null)
            block()
        } finally {
            folder.setReadable(true)
        }
    }

    @Test
    fun aFolderThatCanBeListedButNotEnteredIsNotTakenForAnEmptyOne() = runTest {
        repository().record(camera, start).apply { add(frame(0)) }.close()
        val footage = root.resolve("footage")
        // Both the folder of all footage and the camera's own.
        for (folder in listOf(footage, footage.listFiles()!!.single())) {
            val repository = repository()
            unenterable(folder) {
                assertTrue(ObserveFootageUseCase(repository)(camera).first().isUnreadable, "$folder")
                assertFailsWith<IOException>("$folder") { repository.deleteAll(camera) }
            }
            assertEquals(1, files().size)
            assertEquals(1, ObserveFootageUseCase(repository)(camera).first().segments.size)
        }
    }

    @Test
    fun aCameraFolderThatCannotBeReadIsNotTakenForDeletedWhileItsParentCannotBeEntered() = runTest {
        repository().record(camera, start).apply { add(frame(0)) }.close()
        val footage = repository()
        val folder = root.resolve("footage")
        unreadable(folder.listFiles()!!.single()) {
            assertTrue(ObserveFootageUseCase(footage)(camera).first().isUnreadable)
            // Now it can't even be seen, but it's still there.
            unenterable(folder) { assertTrue(ObserveFootageUseCase(footage)(camera).first().isUnreadable) }
        }
        assertEquals(1, ObserveFootageUseCase(footage)(camera).first().segments.size)
    }

    /** Takes entering [folder] away while [block] runs: it can still be listed, but what's in it can't be seen. */
    private inline fun unenterable(folder: File, block: () -> Unit) {
        folder.setExecutable(false)
        try {
            // Root enters it all the same, and Windows doesn't take entering away this way.
            val inside = folder.listFiles()?.firstOrNull()
            assumeFalse("The folder can still be entered", inside == null || inside.exists())
            block()
        } finally {
            folder.setExecutable(true)
        }
    }

    @Test
    fun aCameraWhoseFolderCannotBeReadLeavesTheOthersAndRecordingAlone() = runTest {
        val porch = CameraId("porch")
        repository().record(camera, start).apply { add(frame(0)) }.close()
        repository().record(porch, start).apply { add(frame(0)) }.close()
        val footage = repository()
        lateinit var writer: FootageWriter
        unreadable(root.resolve("footage/${DefaultFootageRepository.folder(camera)}")) {
            assertTrue(ObserveFootageUseCase(footage)(camera).first().isUnreadable)
            assertEquals(1, ObserveFootageUseCase(footage)(porch).first().segments.size)
            // What keeping footage within its limits deletes.
            footage.delete(footage.observeSegments().first().filter { it.cameraId == porch })
            footage.record(camera, start + 10.seconds).apply { add(frame(0)) }.close()
            writer = footage.record(porch, start + 20.seconds).apply { add(frame(0)) }
        }
        // Looked for again, alongside the one being recorded.
        val timeline = ObserveFootageUseCase(footage)(camera).first()
        assertFalse(timeline.isUnreadable)
        assertEquals(listOf(start, start + 10.seconds), timeline.segments.map { it.start })
        assertEquals(listOf(true), footage.observeSegments().first().filter { it.cameraId == porch }.map { it.isRecording })
        writer.close()
        assertEquals(listOf(start + 20.seconds), repository().observeSegments().first().filter { it.cameraId == porch }.map { it.start })
    }

    @Test
    fun aFolderThatCannotBeReadIsNoLongerSoOnceItIsDeleted() = runTest {
        val folder = root.resolve("footage/${DefaultFootageRepository.folder(camera)}").apply { mkdirs() }
        val footage = repository()
        unreadable(folder) {
            assertTrue(ObserveFootageUseCase(footage)(camera).first().isUnreadable)
            footage.deleteAll(camera)
        }
        assertFalse(folder.exists())
        assertFalse(ObserveFootageUseCase(footage)(camera).first().isUnreadable)
    }

    @Test
    fun deletingACameraWhoseFootageCannotBeReadFailsAndDeletesItOnceItCan() = runTest {
        repository().record(camera, start).apply { add(frame(0)) }.close()
        val footage = root.resolve("footage")
        // Both the folder of all footage and the camera's own.
        for (folder in listOf(footage, footage.listFiles()!!.single())) {
            val repository = repository()
            unreadable(folder) { assertFailsWith<IOException>("$folder") { repository.deleteAll(camera) } }
            assertEquals(1, files().size)
            repository.deleteAll(camera)
            assertEquals(emptyList(), files())
            repository.record(camera, start).apply { add(frame(0)) }.close()
        }
    }

    @Test
    fun deletingAllFootageWhileACameraFolderCannotBeReadDeletesTheOthersAndFails() = runTest {
        val porch = CameraId("porch")
        repository().record(camera, start).apply { add(frame(0)) }.close()
        repository().record(porch, start).apply { add(frame(0)) }.close()
        val footage = repository()
        val delete = DeleteFootageUseCase(footage, NoUnsaved)
        unreadable(root.resolve("footage/${DefaultFootageRepository.folder(camera)}")) {
            assertFailsWith<IOException> { delete.all() }
        }
        // The porch's is deleted all the same, and the door's once its folder can be read.
        assertEquals(DefaultFootageRepository.folder(camera), root.walk().single { it.isFile }.parentFile.name)
        delete.all()
        assertEquals(emptyList(), files())
    }

    @Test
    fun allFootageIsLookedForAgainOnceItsFolderCanBeReadWhileACameraRecords() = runTest {
        repository().record(camera, start).apply { add(frame(0)) }.close()
        val footage = repository()
        lateinit var writer: FootageWriter
        unreadable(root.resolve("footage")) {
            assertTrue(ObserveFootageUseCase(footage)(camera).first().isUnreadable)
            assertTrue(ObserveFootageUseCase(footage)(CameraId("porch")).first().isUnreadable)
            writer = footage.record(camera, start + 10.seconds).apply { add(frame(0)) }
        }
        val timeline = ObserveFootageUseCase(footage)(camera).first()
        assertFalse(timeline.isUnreadable)
        assertEquals(listOf(false, true), timeline.segments.map { it.isRecording })
        writer.add(frame(2_000))
        writer.close()
        assertEquals(listOf(0.seconds, 2.seconds), repository().observeSegments().first().map { it.duration })
    }

    @Test
    fun oneDeletedWhileItIsBeingOpenedIsPassedOver() = runTest {
        assumeFalse("Windows doesn't delete an open file", System.getProperty("os.name").startsWith("Windows"))
        val footage = DefaultFootageRepository(StorageLocation(root.path), Library, Dispatchers.IO)
        // Now and then the file goes just between being looked up and being opened.
        repeat(300) { index ->
            footage.record(camera, start + index.seconds).apply { add(frame(0)); add(frame(2_000)); close() }
            val segment = footage.observeSegments().first().single()
            val reading = List(4) { async(Dispatchers.IO) { footage.read(segment, 2.seconds).collect {} } }
            footage.delete(listOf(segment))
            reading.awaitAll()
        }
    }

    @Test
    fun aSegmentWhoseFileWasRemovedWhileItRecordedIsNoLongerListedOnceItIsClosed() = runTest {
        assumeFalse("Windows doesn't delete an open file", System.getProperty("os.name").startsWith("Windows"))
        val footage = repository()
        val writer = footage.record(camera, start)
        writer.add(frame(0))
        writer.add(frame(1_500))
        assertTrue(root.walk().single { it.isFile }.delete(), "removed by something outside Vigil")

        writer.close()

        assertEquals(emptyList(), footage.observeSegments().first())
        assertEquals(emptyList(), files())
    }

    @Test
    fun aFileThatIsGoneThoughNobodyDeletedItHereFailsToRead() = runTest {
        val footage = repository()
        footage.record(camera, start).apply { add(frame(0)); close() }
        val segment = footage.observeSegments().first().single()
        root.walk().single { it.isFile }.delete()
        assertFailsWith<IOException> { footage.read(segment).toList() }
    }

    /** What's read before it fails, from the start, 2 s and 4 s, of a segment with a keyframe at each, whose file [damage] changed. */
    private suspend fun readDamaged(damage: (ByteArray) -> ByteArray): List<List<Int>> {
        val footage = repository()
        footage.record(camera, start).apply { listOf(0, 2_000, 4_000).forEach { add(frame(it)) }; close() }
        val segment = footage.observeSegments().first().single()
        root.walk().single { it.isFile }.run { writeBytes(damage(readBytes())) }
        return listOf(0.seconds, 2.seconds, 4.seconds).map { from ->
            val read = mutableListOf<Int>()
            assertFailsWith<IOException> { footage.read(segment, from).collect { read += it.at.inWholeMilliseconds.toInt() } }
            read
        }.also { footage.deleteAll(camera) }
    }

    @Test
    fun oneWithNothingLeftToReadFailsToRead() = runTest {
        val damages = mapOf<String, (ByteArray) -> ByteArray>(
            "empty" to { ByteArray(0) },
            "a damaged header" to { it.apply { set(0, 0) } },
            "another version" to { it.apply { set(4, 99) } },
            "only a header" to { it.copyOf(5) },
            "a damaged first piece" to { it.apply { fill(-1, 5, 20) } },
        )
        for ((name, damage) in damages) assertEquals(List(3) { emptyList() }, readDamaged(damage), name)
    }

    @Test
    fun oneDamagedOrCutShortFurtherInIsReadUpToThereAndThenFails() = runTest {
        val lastPiece = 5 + 2 * 122
        val damaged = readDamaged { it.apply { fill(-1, lastPiece, lastPiece + 20) } }
        val cutShort = readDamaged { it.copyOf(it.size - 3) }
        for (read in listOf(damaged, cutShort)) assertEquals(listOf(listOf(0, 2_000), listOf(2_000), listOf(2_000)), read)
    }

    @Test
    fun whoeverIsSlowStillGetsAllThereIsBeforeItFails() = runTest {
        val footage = DefaultFootageRepository(StorageLocation(root.path), Library, Dispatchers.IO)
        footage.record(camera, start).apply { listOf(0, 1_000, 2_000, 3_000, 4_000).forEach { add(frame(it)) }; close() }
        val segment = footage.observeSegments().first().single()
        root.walk().single { it.isFile }.run { writeBytes(readBytes().run { copyOf(size - 3) }) }

        val read = mutableListOf<Int>()
        assertFailsWith<IOException> {
            footage.read(segment).collect {
                // Really waits, unlike a delay in the test's own time, so the rest is read and fails meanwhile.
                withContext(Dispatchers.Default) { delay(50.milliseconds) }
                read += it.at.inWholeMilliseconds.toInt()
            }
        }
        assertEquals(listOf(0, 1_000, 2_000, 3_000), read)
    }

    @Test
    fun aDamagedKeyframeIsNotPassedOffAsAnEarlierOneAndHidesNoneAfterIt() = runTest {
        val footage = repository()
        footage.record(camera, start).apply { listOf(0, 2_000, 4_000).forEach { add(frame(it)) }; close() }
        val segment = footage.observeSegments().first().single()
        // The length of what's in the second piece, after the piece's own 18 bytes.
        val length = 5 + 122 + 18
        root.walk().single { it.isFile }.run { writeBytes(readBytes().apply { fill(-1, length, length + 4) }) }

        val read = mutableListOf<FootageItem>()
        assertFailsWith<IOException> { footage.read(segment, 3.seconds).collect { read += it } }
        assertEquals(emptyList(), read)
        assertEquals(listOf(4.seconds), footage.read(segment, 5.seconds).toList().map { it.at })
    }

    @Test
    fun oneCutShortByACrashIsReadToItsNewEnd() = runTest {
        repository().record(camera, start).apply { listOf(0, 2_000, 4_000).forEach { add(frame(it)) }; close() }
        // As a crash leaves it: not finished, and its last piece only partly written.
        root.walk().single { it.isFile }.run {
            resolveSibling("1800000000000.part").writeBytes(readBytes().run { copyOf(size - 3) })
            delete()
        }

        val footage = repository()
        val segment = footage.observeSegments().first().single()
        assertEquals(2.seconds, segment.duration)
        assertEquals(listOf(0.seconds, 2.seconds), footage.read(segment).toList().map { it.at })
    }

    @Test
    fun deletingRemovesTheFilesButNotWhatIsBeingRecorded() = runTest {
        val footage = repository()
        footage.record(camera, start).apply { add(frame(0)); close() }
        val recording = footage.record(camera, start + 10.seconds).apply { add(frame(0)) }

        footage.delete(footage.observeSegments().first())

        assertEquals(listOf(start + 10.seconds), footage.observeSegments().first().map { it.start })
        assertEquals(listOf("1800000010000.part"), files())
        recording.close()

        footage.deleteAll(camera)
        assertEquals(emptyList(), footage.observeSegments().first())
        assertTrue(root.resolve("footage").list().orEmpty().isEmpty(), "the camera's folder goes with its last segment")
    }

    @Test
    fun oneThatCannotBeDeletedStaysListedUntilItCanAndHoldsUpNoOther() = runTest {
        val footage = repository()
        repeat(3) { footage.record(camera, start + (it * 10).seconds).apply { add(frame(0)); close() } }
        // A folder with something in it can't be deleted, on any system.
        val stuck = root.walk().single { it.name.startsWith("1800000000000") }
        assertTrue(stuck.delete() && stuck.resolve("in use").mkdirs())

        repeat(2) {
            assertFailsWith<IOException> { footage.delete(footage.observeSegments().first()) }
            assertEquals(listOf(start), footage.observeSegments().first().map { it.start })
            assertEquals(listOf(stuck.name), stuck.parentFile.list()!!.toList())
        }

        stuck.resolve("in use").delete()
        footage.deleteAll(camera)
        assertEquals(emptyList(), footage.observeSegments().first())
    }

    @Test
    fun aRecordingThatCannotStartLeavesNothingToRead() = runTest {
        val footage = repository()
        // A folder where the segment's file should go, so it can't be opened.
        assertTrue(root.resolve("footage/${DefaultFootageRepository.folder(camera)}/1800000000000.part").mkdirs())
        assertFailsWith<IOException> { footage.record(camera, start) }

        assertEquals(emptyList(), footage.read(FootageSegment(camera, start, 0.milliseconds, 0)).toList(), "nothing kept of it")
    }

    @Test
    fun aCameraIdCannotLeaveTheFootageFolder() {
        val odd = CameraId("../../etc/câmara 1")
        val folder = DefaultFootageRepository.folder(odd)
        assertTrue(folder.all { it.isLetterOrDigit() || it in "-_%" }, folder)
        assertEquals(odd.value, DefaultFootageRepository.unfolder(folder))
    }

    private object Library : MediaLibrary {
        override val supportsRecording = true
        override suspend fun savePicture(fileName: String, jpeg: ByteArray): MediaLocation = error("unused")
        override suspend fun saveVideo(fileName: String, mimeType: String, write: (RawSink) -> Unit): MediaLocation = error("unused")
        override fun playVideo(fileName: String) = false
        override fun deleteVideo(fileName: String) = Unit
        override fun findVideo(fileName: String, bytes: Long) = null
        override fun freeSpace() = Long.MAX_VALUE
    }

    private object NoUnsaved : UnsavedRecordingRepository {
        override fun observeSize() = flowOf(0L)
        override suspend fun freeSpace() = Long.MAX_VALUE
        override suspend fun retry() = UnsavedRecordingRepository.Retried()
        override suspend fun deleteAll() = Unit
    }
}
