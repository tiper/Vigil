package io.github.tiper.vigil.domain.motion

import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.MediaLocation
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.domain.model.SavedMedia
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.domain.repository.CameraFeedRepository
import io.github.tiper.vigil.domain.repository.MediaRepository
import io.github.tiper.vigil.domain.repository.MotionEventRepository
import io.github.tiper.vigil.domain.repository.Recording
import io.github.tiper.vigil.domain.repository.RecordingKeptException
import io.github.tiper.vigil.domain.repository.UnsavedRecordingRepository
import io.github.tiper.vigil.video.VideoFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class, kotlin.time.ExperimentalTime::class)
class MotionClipsTest {
    private val camera = Camera(CameraId("a"), "Front", StreamSource.Rtsp("rtsp://cam/x"))
    private val feed = MutableSharedFlow<CameraFeed>()
    private val recording = FakeRecording()
    private val events = FakeEvents()

    private val media = FakeMedia(recording, isRecordingSupported = true)
    private val unsaved = FakeUnsaved()

    private fun clips(supported: Boolean = true) =
        MotionClips(FakeFeeds(feed), if (supported) media else FakeMedia(recording, false), events, unsaved)

    private suspend fun send(second: Int) = feed.emit(CameraFeed.Video(VideoFrame(emptyList(), second * 90_000L, second % 2 == 0)))

    @Test
    fun aClipStartsBeforeTheEventAndEndsAfterIt() = runTest(UnconfinedTestDispatcher()) {
        val wanted = Channel<String>(Channel.CONFLATED)
        val keeping = launch { clips().keep(camera, wanted) }
        (0..10).forEach { send(it) }
        wanted.send("event")
        (11..24).forEach { send(it) }
        assertEquals(emptyList(), events.attached, "still within the 15 seconds after the event")
        send(26)
        assertEquals(listOf("event" to "clip.mov"), events.attached)
        assertEquals((4..24).toList() + 26, recording.seconds)
        keeping.cancelAndJoin()
    }

    @Test
    fun aReconnectionEndsTheClip() = runTest(UnconfinedTestDispatcher()) {
        val wanted = Channel<String>(Channel.CONFLATED)
        val keeping = launch { clips().keep(camera, wanted) }
        (100..110).forEach { send(it) }
        wanted.send("event")
        send(112)
        send(0) // The connection dropped, and the new one's clock starts again.
        assertEquals(listOf("event" to "clip.mov"), events.attached)
        keeping.cancelAndJoin()
    }

    @Test
    fun aFrozenClockStillEndsTheClip() = runTest(UnconfinedTestDispatcher()) {
        val wanted = Channel<String>(Channel.CONFLATED)
        val keeping = launch { clips().keep(camera, wanted) }
        wanted.send("event")
        send(0)
        repeat(3_599) { send(0) }
        assertEquals(emptyList(), events.attached, "a minute at 60 frames a second hasn't arrived")
        send(0)
        assertEquals(listOf("event" to "clip.mov"), events.attached)
        assertEquals(3_601, recording.seconds.size)
        keeping.cancelAndJoin()
    }

    @Test
    fun aLongLeadUpLeavesTheClipItsFullLength() = runTest(UnconfinedTestDispatcher()) {
        val wanted = Channel<String>(Channel.CONFLATED)
        val keeping = launch { clips().keep(camera, wanted) }
        repeat(PreRoll.MAX_FRAMES - 1) { send(0) }
        wanted.send("event")
        send(0)
        (1..14).forEach { send(it) }
        assertEquals(emptyList(), events.attached, "still within the 15 seconds after the event")
        send(15)
        assertEquals(listOf("event" to "clip.mov"), events.attached)
        assertEquals(PreRoll.MAX_FRAMES + 15, recording.seconds.size)
        keeping.cancelAndJoin()
    }

    @Test
    fun aClipCutShortIsStillSaved() = runTest(UnconfinedTestDispatcher()) {
        val wanted = Channel<String>(Channel.CONFLATED)
        val keeping = launch { clips().keep(camera, wanted) }
        send(0)
        wanted.send("event")
        send(1)
        keeping.cancelAndJoin()
        assertEquals(listOf("event" to "clip.mov"), events.attached)
    }

    @Test
    fun aClipCancelledAsItEndsIsStillSaved() = runTest(UnconfinedTestDispatcher()) {
        val wanted = Channel<String>(Channel.CONFLATED)
        val keeping = launch { clips().keep(camera, wanted) }
        send(0)
        wanted.send("event")
        send(1)
        recording.onVideo = { keeping.cancel() }
        send(16)
        keeping.join()
        assertEquals(listOf("event" to "clip.mov"), events.attached)
    }

    @Test
    fun aClipThatCannotBeStartedIsDiscarded() = runTest(UnconfinedTestDispatcher()) {
        val wanted = Channel<String>(Channel.CONFLATED)
        val keeping = launch { clips().keep(camera, wanted) }
        recording.onVideo = { error("Disk full") }
        wanted.send("event")
        send(0)
        assertTrue(recording.discarded)
        keeping.cancelAndJoin()
    }

    @Test
    fun aClipCancelledAsItStartsIsDiscarded() = runTest(UnconfinedTestDispatcher()) {
        val wanted = Channel<String>(Channel.CONFLATED)
        val keeping = launch { clips().keep(camera, wanted) }
        recording.onVideo = {
            keeping.cancel()
            throw CancellationException()
        }
        wanted.send("event")
        send(0)
        keeping.join()
        assertTrue(recording.discarded)
    }

    @Test
    fun aClipOfAnEventRemovedMeanwhileIsDeleted() = runTest(UnconfinedTestDispatcher()) {
        val wanted = Channel<String>(Channel.CONFLATED)
        val keeping = launch { clips().keep(camera, wanted) }
        send(0)
        wanted.send("event")
        send(1)
        events.gone = true
        keeping.cancelAndJoin()
        assertEquals(listOf("clip.mov"), media.deleted)
    }

    @Test
    fun aClipThatCannotBeSavedIsKeptForItsEvent() = runTest(UnconfinedTestDispatcher()) {
        val wanted = Channel<String>(Channel.CONFLATED)
        val keeping = launch { clips().keep(camera, wanted) }
        recording.saves = false
        send(0)
        wanted.send("event")
        send(1)
        keeping.cancelAndJoin()
        assertTrue(recording.kept)
        assertEquals(listOf("event" to "clip.mov"), events.attached, "saved later under the same name")
    }

    @Test
    fun aClipIsNotKeptOnceKeptRecordingsTakeTheirShare() = runTest(UnconfinedTestDispatcher()) {
        unsaved.bytes = 100L * 1024 * 1024
        assertNotKept()
    }

    @Test
    fun aClipIsNotKeptOnceAnotherVigilsTakeTheirShare() = runTest(UnconfinedTestDispatcher()) {
        unsaved.othersBytes = 100L * 1024 * 1024
        assertNotKept()
    }

    @Test
    fun aClipIsNotKeptWhereItWouldLeaveLittleRoom() = runTest(UnconfinedTestDispatcher()) {
        unsaved.free = 500L * 1024 * 1024 - 1
        assertNotKept()
    }

    private suspend fun TestScope.assertNotKept() {
        val wanted = Channel<String>(Channel.CONFLATED)
        val keeping = launch { clips().keep(camera, wanted) }
        recording.saves = false
        send(0)
        wanted.send("event")
        send(1)
        keeping.cancelAndJoin()
        assertFalse(recording.kept)
        assertEquals(emptyList(), events.attached)
    }

    @Test
    fun afterAKeptClipNoOtherStartsForAMinute() = runTest(UnconfinedTestDispatcher()) {
        val wanted = Channel<String>(Channel.CONFLATED)
        val keeping = launch { clips().keep(camera, wanted) }
        recording.saves = false
        send(0)
        wanted.send("first")
        (1..16).forEach { send(it) }
        assertTrue(recording.kept)
        wanted.send("second")
        (17..20).forEach { send(it) }
        assertEquals(1, media.started)
        advanceTimeBy(1.minutes)
        runCurrent()
        send(21)
        assertEquals(2, media.started)
        keeping.cancelAndJoin()
    }

    @Test
    fun noEventNoClip() = runTest(UnconfinedTestDispatcher()) {
        val keeping = launch { clips().keep(camera, Channel(Channel.CONFLATED)) }
        (0..30).forEach { send(it) }
        keeping.cancelAndJoin()
        assertTrue(recording.seconds.isEmpty())
    }

    @Test
    fun onlyWhereRecordingWorksAndVideoReachesVigil() {
        assertTrue(clips().canKeep(camera))
        assertFalse(clips(supported = false).canKeep(camera))
        assertFalse(clips().canKeep(camera.copy(source = StreamSource.Mjpeg("http://cam/x"))))
    }

    /** Like the real one, does nothing for a caller that's been cancelled. */
    private class FakeRecording : Recording {
        val seconds = mutableListOf<Int>()
        var onVideo: () -> Unit = {}
        var discarded = false
        var saves = true
        var kept = false
        override suspend fun addFrame(jpeg: ByteArray, timestamp: Duration) = true
        override suspend fun addVideo(frame: VideoFrame): Boolean {
            onVideo()
            seconds += (frame.timestamp / 90_000).toInt()
            return true
        }
        override suspend fun addSound(chunk: AudioChunk) = true
        override val hasContent get() = seconds.isNotEmpty()
        override val isFull = false
        override suspend fun finish(keepUnsaved: Boolean): SavedMedia {
            currentCoroutineContext().ensureActive()
            if (saves) return SavedMedia("clip.mov", MediaLocation.Downloads)
            if (!keepUnsaved) error("No room")
            kept = true
            throw RecordingKeptException("clip.mov", IllegalStateException("No room"))
        }
        override suspend fun discard() {
            currentCoroutineContext().ensureActive()
            discarded = true
        }
    }

    private class FakeMedia(private val recording: Recording, override val isRecordingSupported: Boolean) : MediaRepository {
        override suspend fun saveSnapshot(cameraName: String, jpeg: ByteArray, orientation: PictureOrientation) = error("unused")
        var started = 0
        override suspend fun startRecording(cameraName: String, orientation: PictureOrientation, at: kotlin.time.Instant?) = recording.also { started++ }
        override suspend fun playVideo(fileName: String) = false
        val deleted = mutableListOf<String>()
        override suspend fun deleteVideo(fileName: String) { deleted += fileName }
    }

    private class FakeUnsaved : UnsavedRecordingRepository {
        var bytes = 0L

        /** Kept by another Vigil that's running, which this one doesn't list. */
        var othersBytes = 0L
        var free = Long.MAX_VALUE
        override fun observeSize(): Flow<Long> = flowOf(bytes)
        override suspend fun sizeOnDisk() = bytes + othersBytes
        override suspend fun freeSpace() = free
        override suspend fun retry() = UnsavedRecordingRepository.Retried()
        override suspend fun deleteAll() = Unit
    }

    private class FakeFeeds(private val feed: Flow<CameraFeed>) : CameraFeedRepository {
        override fun frames(camera: Camera): Flow<CameraFeed> = emptyFlow()
        override fun encodedFrames(camera: Camera) = feed
        override fun retry(camera: Camera) = Unit
        override fun stats(camera: Camera): Flow<StreamStats?> = emptyFlow()
        override fun audio(camera: Camera): Flow<AudioChunk> = emptyFlow()
    }

    private class FakeEvents : MotionEventRepository {
        val attached = mutableListOf<Pair<String, String>>()
        override fun observeEvents(): Flow<List<MotionEvent>> = emptyFlow()
        override fun observeUnseenCount(): Flow<Int> = emptyFlow()
        override suspend fun picture(id: String): ByteArray? = null
        override suspend fun add(event: MotionEvent) = Unit
        var gone = false
        override suspend fun attachClip(id: String, fileName: String): Boolean {
            if (gone) return false
            attached += id to fileName
            return true
        }
        override suspend fun remove(id: String): MotionEvent? = null
        override suspend fun remove(ids: Set<String>): List<MotionEvent> = emptyList()
        override suspend fun restore(events: List<MotionEvent>) = Unit
        override suspend fun markSeen() = Unit
    }
}
