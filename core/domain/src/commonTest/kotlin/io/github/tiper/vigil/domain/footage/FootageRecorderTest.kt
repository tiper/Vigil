package io.github.tiper.vigil.domain.footage

import io.github.tiper.vigil.domain.FakeCameraRepository
import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import io.github.tiper.vigil.domain.model.AudioChunk
import io.github.tiper.vigil.domain.model.BackgroundRecording
import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageItem
import io.github.tiper.vigil.domain.model.FootageRetention
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.model.MotionSettings
import io.github.tiper.vigil.domain.model.RecordingMode
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.model.StreamStats
import io.github.tiper.vigil.domain.model.ViewSettings
import io.github.tiper.vigil.domain.motion.MotionActivity
import io.github.tiper.vigil.domain.repository.CameraFeedRepository
import io.github.tiper.vigil.domain.repository.FootageRepository
import io.github.tiper.vigil.domain.repository.FootageWriter
import io.github.tiper.vigil.domain.repository.SettingsRepository
import io.github.tiper.vigil.domain.usecase.RetentionDeletesUseCase
import io.github.tiper.vigil.video.VideoFrame
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTime::class)
class FootageRecorderTest {
    private val epoch = Instant.fromEpochSeconds(1_800_000_000)
    private val camera = Camera(CameraId("a"), "Front", StreamSource.Rtsp("rtsp://cam/x"), motion = MotionSettings(enabled = true))
    private val cameras = FakeCameraRepository().apply { cameras.value = listOf(camera) }
    private val feed = MutableSharedFlow<CameraFeed>()
    private val footage = FakeFootage()
    private val activity = MotionActivity()
    private val settings = FakeSettings()
    private var second = 0

    private fun TestScope.recorder(mode: RecordingMode, allowed: Flow<Boolean> = MutableStateFlow(true)): FootageRecorder {
        settings.settings.update { it.copy(recording = mapOf(camera.id to mode)) }
        return FootageRecorder(cameras, FakeFeeds(feed), footage, activity, settings).also {
            it.now = { epoch + second.seconds }
            it.start(backgroundScope + UnconfinedTestDispatcher(testScheduler), allowed)
        }
    }

    /** A frame a second, a keyframe every other second. */
    private suspend fun send(at: Int, keyframe: Boolean = at % 2 == 0, clock: Int = at) {
        second = at
        feed.emit(CameraFeed.Video(VideoFrame(emptyList(), clock * 90_000L, keyframe)))
    }

    private fun motion(at: Int) {
        second = at
        activity.report(camera.id)
    }

    @Test
    fun alwaysStartsAtTheFirstKeyframe() = runTest {
        recorder(RecordingMode.Always)
        send(1)
        (2..5).forEach { send(it) }
        assertEquals(listOf(2, 3, 4, 5), footage.seconds())
        assertEquals(epoch + 2.seconds, footage.tapes.single().start)
    }

    @Test
    fun aNewSegmentStartsAtAKeyframeEveryCoupleOfMinutes() = runTest {
        recorder(RecordingMode.Always)
        (1..121).forEach { send(it) }
        assertEquals(1, footage.tapes.size, "started at 2, and 121 isn't a keyframe")
        send(122)
        assertEquals(listOf(2, 122), footage.tapes.map { (it.start - epoch).inWholeSeconds.toInt() })
        assertTrue(footage.tapes[0].closed)
        assertEquals(listOf(Duration.ZERO), footage.tapes[1].items.map { it.at })
    }

    @Test
    fun theNextSegmentHasItsFirstKeyframeBeforeTheLastOneIsFinished() = runTest {
        recorder(RecordingMode.Always)
        (1..122).forEach { send(it) }
        val next = epoch + 122.seconds
        assertEquals(listOf("starts" to next, "first piece" to next, "finished" to epoch + 2.seconds), footage.events.takeLast(3))
        assertEquals((2..122).toList(), footage.seconds(), "nothing lost or doubled")
    }

    @Test
    fun theLastSegmentIsFinishedEvenWhenTheNextCannotBeWritten() = runTest {
        recorder(RecordingMode.Always)
        (1..121).forEach { send(it) }
        footage.full = true
        send(122)
        assertEquals(listOf(true, true), footage.tapes.map { it.closed })
    }

    @Test
    fun onANearlyFullDeviceTheSegmentEndingMakesRoomForTheNext() = runTest {
        recorder(RecordingMode.Always)
        (1..121).forEach { send(it) }
        val ending = FootageSegment(camera.id, epoch + 2.seconds, 119.seconds, 200_000_000)
        footage.segments.value = listOf(ending)
        footage.open = ending
        footage.free = 400_000_000
        send(122)
        assertEquals(listOf(ending), footage.deleted)
        assertEquals(epoch + 122.seconds, footage.tapes.last().start, "recording goes on")
        assertEquals(listOf(Duration.ZERO), footage.tapes.last().items.map { it.at }, "from the keyframe it was cut at")
        val next = epoch + 122.seconds
        assertEquals(listOf("finished" to epoch + 2.seconds, "starts" to next, "first piece" to next), footage.events.takeLast(3))
        assertEquals(1, footage.events.count { it == "finished" to epoch + 2.seconds }, "finished once")
    }

    @Test
    fun aCameraThatStopsSendingKeyframesStillEndsItsSegment() = runTest {
        recorder(RecordingMode.Always)
        send(0)
        (1..200).forEach { send(it, keyframe = false) }
        assertTrue(footage.tapes.single().closed, "a minute past the couple of minutes")
        assertEquals((0..179).toList(), footage.seconds(), "nothing plays from what follows, so it waits for a keyframe")
        send(201, keyframe = true)
        assertEquals(epoch + 201.seconds, footage.tapes.last().start)
    }

    @Test
    fun whatIsHeldBeforeMotionStaysShortWithoutKeyframes() = runTest {
        recorder(RecordingMode.Motion)
        send(0)
        (1..100).forEach { send(it, keyframe = false) }
        motion(100)
        send(101, keyframe = false)
        assertEquals(emptyList(), footage.tapes, "a minute and a half from the last keyframe is nothing worth keeping")
        send(102, keyframe = true)
        assertEquals(epoch + 102.seconds, footage.tapes.single().start)
    }

    @Test
    fun aCameraWithLongGapsBetweenKeyframesKeepsTheLatestOneHeld() = runTest {
        recorder(RecordingMode.Motion)
        (0..61).forEach { send(it, keyframe = it % 59 == 0) }
        motion(62)
        send(62, keyframe = false)
        assertEquals(epoch + 59.seconds, footage.tapes.single().start, "the keyframe at 59 is still recent")
    }

    @Test
    fun whatIsHeldBeforeMotionStaysSmallWithoutKeyframes() = runTest {
        recorder(RecordingMode.Motion)
        val megabyte = listOf(ByteArray(1024 * 1024))
        send(0)
        repeat(64) { feed.emit(CameraFeed.Video(VideoFrame(megabyte, it.toLong(), isKeyframe = false))) }
        motion(1)
        send(1, keyframe = false)
        assertEquals(emptyList(), footage.tapes, "64 MB on from the only keyframe, nothing is held")
        send(2, keyframe = true)
        assertEquals(epoch + 2.seconds, footage.tapes.single().start)
    }

    @Test
    fun whatIsHeldBeforeMotionKeepsWhatFitsFromALaterKeyframe() = runTest {
        recorder(RecordingMode.Motion)
        val megabyte = listOf(ByteArray(1024 * 1024))
        repeat(100) { feed.emit(CameraFeed.Video(VideoFrame(megabyte, it.toLong(), isKeyframe = it % 10 == 0))) }
        motion(1)
        send(1, keyframe = false)
        val first = footage.tapes.single().items.first() as FootageItem.Video
        assertEquals(40, first.frame.timestamp)
        assertTrue(first.frame.isKeyframe)
    }

    @Test
    fun manyTinyPiecesCountForMoreThanTheirData() = runTest {
        recorder(RecordingMode.Motion)
        val slices = List(10_000) { ByteArray(0) }
        send(0)
        repeat(300) { feed.emit(CameraFeed.Video(VideoFrame(slices, it.toLong(), isKeyframe = false))) }
        motion(1)
        send(1, keyframe = false)
        assertEquals(emptyList(), footage.tapes)
    }

    @Test
    fun onMotionNothingIsRecordedUntilSomethingMoves() = runTest {
        recorder(RecordingMode.Motion)
        (0..30).forEach { send(it) }
        assertEquals(emptyList(), footage.tapes)
    }

    @Test
    fun onMotionItStartsAFewSecondsBeforeAndEndsAFewAfter() = runTest {
        recorder(RecordingMode.Motion)
        (0..20).forEach { send(it) }
        motion(20)
        (21..34).forEach { send(it) }
        assertEquals(false, footage.tapes.single().closed, "still within the 15 seconds after")
        send(35)
        assertTrue(footage.tapes.single().closed)
        assertEquals((14..34).toList(), footage.seconds(), "from the last keyframe 5 seconds before")
    }

    @Test
    fun motionThatGoesOnKeepsItRecording() = runTest {
        recorder(RecordingMode.Motion)
        (0..10).forEach { send(it) }
        motion(10)
        (11..20).forEach { send(it) }
        motion(20)
        (21..34).forEach { send(it) }
        assertEquals(false, footage.tapes.single().closed)
        send(36)
        assertTrue(footage.tapes.single().closed)
    }

    @Test
    fun onMotionNeedsMotionDetectionOn() = runTest {
        cameras.cameras.value = listOf(camera.copy(motion = MotionSettings(enabled = false)))
        val recorder = recorder(RecordingMode.Motion)
        assertEquals(0, recorder.recording.value)
    }

    @Test
    fun aNewConnectionWaitsForItsFirstKeyframe() = runTest {
        recorder(RecordingMode.Always)
        send(0)
        send(1)
        send(2, keyframe = false, clock = 0)
        send(3, keyframe = false, clock = 1)
        send(4, keyframe = true, clock = 2)
        assertEquals(listOf(0, 1, 4), footage.seconds())
    }

    @Test
    fun stopsWhenNoLongerAllowedAndFinishesTheSegment() = runTest {
        val allowed = MutableStateFlow(true)
        val recorder = recorder(RecordingMode.Always, allowed)
        send(0)
        assertEquals(1, recorder.recording.value)
        allowed.value = false
        assertEquals(0, recorder.recording.value)
        assertTrue(footage.tapes.single().closed)
    }

    @Test
    fun renamingACameraDoesNotInterruptIt() = runTest {
        recorder(RecordingMode.Always)
        send(0)
        cameras.cameras.value = listOf(camera.copy(name = "Front door"))
        send(1)
        assertEquals(listOf(0, 1), footage.seconds())
        assertEquals(false, footage.tapes.single().closed)
    }

    @Test
    fun jpegCamerasAreRecordedToo() = runTest {
        val pieces = MutableSharedFlow<Any>()
        settings.settings.update { it.copy(recording = mapOf(camera.id to RecordingMode.Always)) }
        @Suppress("UNCHECKED_CAST")
        FootageRecorder(cameras, FakeFeeds(pieces as Flow<CameraFeed>), footage, activity, settings)
            .start(backgroundScope + UnconfinedTestDispatcher(testScheduler))
        pieces.emit(CameraFeed.Connecting)
        pieces.emit(CameraFeed.Frame(byteArrayOf(1)))
        pieces.emit(CameraFeed.Frame(byteArrayOf(2)))
        assertEquals(2, footage.tapes.single().items.count { it is FootageItem.Picture })
    }

    @Test
    fun oldFootageGoesWhenASegmentEnds() = runTest {
        val old = FootageSegment(camera.id, epoch - 1_000.seconds, 120.seconds, 900_000_000)
        val older = FootageSegment(camera.id, epoch - 2_000.seconds, 120.seconds, 900_000_000)
        footage.segments.value = listOf(older, old)
        settings.settings.update { it.copy(retention = FootageRetention(maxGigabytes = 1)) }
        recorder(RecordingMode.Always)
        assertEquals(listOf(older), footage.deleted, "what's over the limit goes as recording starts")
    }

    @Test
    fun aFullDeviceMakesRoomOrWaits() = runTest {
        footage.free = 100_000_000
        recorder(RecordingMode.Always)
        send(0)
        assertEquals(emptyList(), footage.tapes, "nothing to delete, so nothing is recorded")
    }

    @Test
    fun footageThatCannotBeDeletedMakesWayForTheNextOldest() = runTest {
        val old = FootageSegment(camera.id, epoch - 1_000.seconds, 120.seconds, 900_000_000)
        val stuck = FootageSegment(camera.id, epoch - 2_000.seconds, 120.seconds, 900_000_000)
        footage.segments.value = listOf(stuck, old)
        footage.stuck = stuck
        footage.free = 100_000_000
        recorder(RecordingMode.Always)
        send(0)
        assertEquals(listOf(old), footage.deleted)
        assertEquals(1, footage.tapes.size)

        send(120)
        assertEquals(2, footage.tapes.size, "nor does it interrupt what's recorded next")
    }

    /** The camera went offline in the middle of a segment, which stays open until it's back. */
    @Test
    fun aSegmentLeftOpenMakesWayForTheNextOldest() = runTest {
        val old = FootageSegment(camera.id, epoch - 1_000.seconds, 120.seconds, 900_000_000)
        val open = FootageSegment(CameraId("offline"), epoch - 2_000.seconds, 60.seconds, 900_000_000)
        footage.segments.value = listOf(open, old)
        footage.open = open
        footage.free = 100_000_000
        recorder(RecordingMode.Always)
        send(0)
        assertEquals(listOf(old), footage.deleted)
        assertEquals(1, footage.tapes.size)
    }

    @Test
    fun footageThatCannotBeDeletedIsLeftOutOfTheLimit() = runTest {
        val old = FootageSegment(camera.id, epoch - 1_000.seconds, 120.seconds, 900_000_000)
        val stuck = FootageSegment(camera.id, epoch - 2_000.seconds, 120.seconds, 900_000_000)
        footage.segments.value = listOf(stuck, old)
        footage.stuck = stuck
        settings.settings.update { it.copy(retention = FootageRetention(maxGigabytes = 1)) }
        recorder(RecordingMode.Always)
        send(0)
        send(120)
        assertEquals(2, footage.tapes.size, "recording goes on")
        assertEquals(listOf(stuck, old), footage.segments.value, "what can't be deleted doesn't cost the rest")
    }

    @Test
    fun footageThatCannotBeDeletedIsNotedOnce() = runTest {
        fun noted() = Diagnostics.recent.count { "footage PROBLEM" in it }
        val before = noted()
        val stuck = FootageSegment(camera.id, epoch - 1_000.seconds, 120.seconds, 1_900_000_000)
        footage.segments.value = listOf(stuck)
        footage.stuck = stuck
        settings.settings.update { it.copy(retention = FootageRetention(maxGigabytes = 1)) }
        recorder(RecordingMode.Always)
        send(0)
        send(120)
        assertEquals(before + 1, noted())
    }

    private fun FakeFootage.seconds() = tapes.flatMap { tape -> tape.items.map { (tape.start + it.at - epoch).inWholeSeconds.toInt() } }

    @Test
    fun onlyLimitsThatDeleteMoreSaySo() = runTest {
        val footage = FakeFootage()
        val settings = FakeSettings()
        val deletes = RetentionDeletesUseCase(footage, settings)
        assertFalse(deletes(FootageRetention(maxGigabytes = 1)), "nothing recorded")

        val now = Clock.System.now()
        footage.segments.value = listOf(5, 1).map { FootageSegment(CameraId("a"), now - it.days, 2.minutes, 800_000_000) }
        assertTrue(deletes(FootageRetention(maxGigabytes = 1)))
        assertTrue(deletes(FootageRetention(maxGigabytes = 10, maxDays = 3)))
        assertFalse(deletes(FootageRetention(maxGigabytes = 5)))
        assertFalse(deletes(FootageRetention(maxGigabytes = 25, maxDays = 30)))

        settings.settings.value = ViewSettings(retention = FootageRetention(maxGigabytes = 1))
        assertFalse(deletes(FootageRetention(maxGigabytes = 5)), "more room than now")
    }

    private class Tape(val start: Instant, private val footage: FakeFootage) : FootageWriter {
        val items = mutableListOf<FootageItem>()
        var closed = false

        override suspend fun add(item: FootageItem) {
            check(!footage.full) { "No room" }
            if (items.isEmpty()) footage.events += "first piece" to start
            items += item
        }

        override suspend fun close() {
            closed = true
            footage.events += "finished" to start
            if (footage.open?.start == start) footage.open = null
        }
    }

    private class FakeFootage : FootageRepository {
        val tapes = mutableListOf<Tape>()

        /** What happened to each tape, by when it starts, in order. */
        val events = mutableListOf<Pair<String, Instant>>()

        /** Writing fails, as on a full disk. */
        var full = false
        val segments = MutableStateFlow<List<FootageSegment>>(emptyList())
        val deleted = mutableListOf<FootageSegment>()
        var free = Long.MAX_VALUE

        /** One that can't be deleted. */
        var stuck: FootageSegment? = null

        /** One still being recorded, which is passed over. */
        var open: FootageSegment? = null

        override val isSupported = true
        override val background = BackgroundRecording.WhileRunning
        override fun observeSegments(): Flow<List<FootageSegment>> = segments
        override suspend fun record(cameraId: CameraId, start: Instant): FootageWriter = Tape(start, this).also {
            tapes += it
            events += "starts" to start
        }
        override fun read(segment: FootageSegment, from: Duration, follow: Boolean): Flow<FootageItem> = emptyFlow()
        override suspend fun delete(segments: List<FootageSegment>) {
            val gone = segments - setOfNotNull(stuck, open)
            deleted += gone
            if (free != Long.MAX_VALUE) free += gone.sumOf { it.bytes }
            this.segments.update { it - gone.toSet() }
            check(stuck !in segments) { "In use" }
        }

        override suspend fun deleteAll(cameraId: CameraId) = Unit
        override suspend fun freeSpace(): Long = free
    }

    private class FakeFeeds(private val feed: Flow<CameraFeed>) : CameraFeedRepository {
        override fun frames(camera: Camera): Flow<CameraFeed> = emptyFlow()
        override fun encodedFrames(camera: Camera): Flow<CameraFeed> = feed
        override fun retry(camera: Camera) = Unit
        override fun stats(camera: Camera): Flow<StreamStats?> = emptyFlow()
        override fun audio(camera: Camera): Flow<AudioChunk> = emptyFlow()
    }

    private class FakeSettings : SettingsRepository {
        val settings = MutableStateFlow(ViewSettings())
        override fun observeViewSettings(): Flow<ViewSettings> = settings
        override suspend fun updateViewSettings(transform: (ViewSettings) -> ViewSettings) = settings.update(transform)
    }
}
