package io.github.tiper.vigil.feature.recordings

import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.usecase.DeleteFootageUseCase
import io.github.tiper.vigil.domain.usecase.ExportFootageUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraUseCase
import io.github.tiper.vigil.domain.usecase.ObserveFootageUseCase
import io.github.tiper.vigil.domain.usecase.ObserveMotionEventsUseCase
import io.github.tiper.vigil.domain.usecase.ReadFootageUseCase
import io.github.tiper.vigil.domain.usecase.RecordingResults
import io.github.tiper.vigil.testing.FakeCameras
import io.github.tiper.vigil.testing.FakeFootage
import io.github.tiper.vigil.testing.FakeMedia
import io.github.tiper.vigil.testing.FakeMotionEvents
import io.github.tiper.vigil.testing.camera
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalTime::class, ExperimentalCoroutinesApi::class)
class RecordingsViewModelTest {
    private val epoch = Instant.fromEpochSeconds(1_800_000_000)
    private val door = CameraId("door")
    private val footage = FakeFootage().apply { segments.value = listOf(FootageSegment(door, epoch, 60.seconds, 1)) }

    /** Motion at 20 s, 40 s and 57 s into the footage, and one on another camera. */
    private val events = FakeMotionEvents(
        event("a", 20), event("b", 40), event("c", 57),
        MotionEvent("other", CameraId("porch"), "porch", epoch + 30.seconds, jpeg = null),
    )

    private fun event(id: String, second: Int) = MotionEvent(id, door, "door", epoch + second.seconds, jpeg = null)

    private fun at(second: Int) = epoch + second.seconds

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    /** The recordings of the door, watched as the screen would. */
    private fun TestScope.recordings(): RecordingsViewModel {
        val viewModel = RecordingsViewModel(
            cameraId = door,
            observeCamera = ObserveCameraUseCase(FakeCameras(camera("door"))),
            observeFootage = ObserveFootageUseCase(footage),
            observeEvents = ObserveMotionEventsUseCase(events),
            readFootage = ReadFootageUseCase(footage),
            exportFootage = ExportFootageUseCase(footage, FakeMedia(), RecordingResults()),
            deleteFootage = DeleteFootageUseCase(footage),
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.state.collect {} }
        return viewModel
    }

    @Test
    fun opensPausedOnTheLastMomentsRecorded() = runTest {
        val recordings = recordings()
        assertEquals(at(50), recordings.position.value)
        assertFalse(recordings.state.value.playing)
        assertEquals(listOf("a", "b", "c"), recordings.state.value.events.map { it.id })
    }

    @Test
    fun scrubbingWhilePlayingPicksPlayingBackUp() = runTest {
        val recordings = recordings()
        recordings.toggle()
        assertTrue(recordings.state.value.playing)

        recordings.scrub(at(10))
        assertFalse(recordings.state.value.playing)
        recordings.scrub(at(12))
        recordings.endScrub()

        assertEquals(at(12), recordings.position.value)
        assertTrue(recordings.state.value.playing)
    }

    @Test
    fun scrubbingWhilePausedStaysPaused() = runTest {
        val recordings = recordings()
        recordings.scrub(at(10))
        recordings.endScrub()
        assertFalse(recordings.state.value.playing)
    }

    @Test
    fun aMomentOutsideTheFootageIsKeptWithinIt() = runTest {
        val recordings = recordings()
        recordings.seek(epoch - 30.seconds)
        assertEquals(epoch, recordings.position.value)
        recordings.skip(5.seconds)
        assertEquals(at(5), recordings.position.value)
    }

    @Test
    fun eventsAreJumpedToJustBeforeTheyHappen() = runTest {
        val recordings = recordings()
        assertTrue(recordings.hasEvent(next = true, recordings.position.value))
        recordings.toEvent(next = true)
        assertEquals(at(54), recordings.position.value)
        assertTrue(recordings.state.value.playing)
        assertFalse(recordings.hasEvent(next = true, recordings.position.value))

        recordings.toEvent(next = false)
        assertEquals(at(37), recordings.position.value)
        recordings.toEvent(next = false)
        assertEquals(at(17), recordings.position.value)
        assertFalse(recordings.hasEvent(next = false, recordings.position.value))
    }

    @Test
    fun previousSkipsTheEventJustJumpedTo() = runTest {
        val recordings = recordings()
        recordings.seek(at(17))
        // Playing on a few seconds from where "previous" landed must not land there again.
        recordings.seek(at(20))
        recordings.toEvent(next = false)
        assertEquals(at(20), recordings.position.value)
    }

    @Test
    fun speedGoesRoundOneTwoFour() = runTest {
        val recordings = recordings()
        assertEquals(1, recordings.state.value.speed)
        recordings.cycleSpeed()
        assertEquals(2, recordings.state.value.speed)
        recordings.cycleSpeed()
        assertEquals(4, recordings.state.value.speed)
        recordings.cycleSpeed()
        assertEquals(1, recordings.state.value.speed)
    }

    @Test
    fun deletingTakesTheFootageAway() = runTest {
        val recordings = recordings()
        recordings.deleteAll()
        assertNull(recordings.position.value)
        assertEquals(emptyList(), footage.segments.value)
    }

    @Test
    fun aDeleteThatFailsLeavesTheAppRunning() = runTest {
        val recordings = recordings()
        footage.failing = true
        recordings.deleteAll()
        assertEquals(1, footage.segments.value.size)
    }
}
