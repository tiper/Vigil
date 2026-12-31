package io.github.tiper.vigil.feature.motion

import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.Detection
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.usecase.DeleteMotionClipsUseCase
import io.github.tiper.vigil.domain.usecase.GetMotionEventPictureUseCase
import io.github.tiper.vigil.domain.usecase.MarkMotionEventsSeenUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCamerasUseCase
import io.github.tiper.vigil.domain.usecase.ObserveFootageUseCase
import io.github.tiper.vigil.domain.usecase.ObserveMotionEventsUseCase
import io.github.tiper.vigil.domain.usecase.PlayMotionClipUseCase
import io.github.tiper.vigil.domain.usecase.RemoveMotionEventUseCase
import io.github.tiper.vigil.domain.usecase.RemoveMotionEventsUseCase
import io.github.tiper.vigil.domain.usecase.RestoreMotionEventsUseCase
import io.github.tiper.vigil.domain.usecase.SaveMotionEventPictureUseCase
import io.github.tiper.vigil.testing.FakeCameras
import io.github.tiper.vigil.testing.FakeFootage
import io.github.tiper.vigil.testing.FakeMedia
import io.github.tiper.vigil.testing.FakeMotionEvents
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalTime::class, ExperimentalCoroutinesApi::class)
class MotionEventsViewModelTest {
    private val epoch = Instant.fromEpochSeconds(1_800_000_000)
    private val door = CameraId("door")
    private val porch = CameraId("porch")

    /** Newest first: someone at the porch, then at the door, then plain motion at the door days before. */
    private val events = FakeMotionEvents(
        event("old", door, 0, Detection.Motion),
        event("visitor", door, 3 * 86_400, Detection.Person, clip = "visitor.mp4"),
        event("parcel", porch, 3 * 86_400 + 60, Detection.Person),
    )
    private val media = FakeMedia()
    private val footage = FakeFootage()

    private fun event(id: String, camera: CameraId, second: Int, kind: Detection, clip: String? = null) =
        MotionEvent(id, camera, camera.value, epoch + second.seconds, jpeg = null, detection = kind, clip = clip)

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    /** The log, watched as the screen would. */
    private fun TestScope.log(): MotionEventsViewModel {
        val viewModel = MotionEventsViewModel(
            observeEvents = ObserveMotionEventsUseCase(events),
            observeCameras = ObserveCamerasUseCase(FakeCameras()),
            markSeen = MarkMotionEventsSeenUseCase(events),
            getPicture = GetMotionEventPictureUseCase(events),
            removeEvent = RemoveMotionEventUseCase(events),
            removeEvents = RemoveMotionEventsUseCase(events),
            restoreEvents = RestoreMotionEventsUseCase(events),
            deleteClips = DeleteMotionClipsUseCase(media),
            playClip = PlayMotionClipUseCase(media),
            savePicture = SaveMotionEventPictureUseCase(events, media),
            observeFootage = ObserveFootageUseCase(footage),
            appScope = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler)),
        )
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.state.collect {} }
        return viewModel
    }

    private fun MotionEventsViewModel.shown() = state.value.shown.map { it.id }

    @Test
    fun aRemoveThatFailsSaysSoAndLeavesTheEvents() = runTest {
        val log = log()
        events.failing = true

        assertNull(log.remove(events.events.value.first()))
        assertNull(log.remove(log.state.value.days.first().happenings.first()))
        assertNull(log.clearShown())
        assertEquals(listOf("parcel", "visitor", "old"), log.shown())
    }

    @Test
    fun removingWhatIsAlreadyGoneIsNoFailure() = runTest {
        val log = log()
        val event = events.events.value.first()
        val row = log.state.value.days.first().happenings.first()
        events.remove(row.events.mapTo(HashSet()) { it.id } + event.id)
        // As with the real log, what's already gone is no failure even while pictures can't be deleted.
        events.failing = true

        assertEquals(emptyList(), log.remove(event))
        assertEquals(emptyList(), log.remove(row))
    }

    @Test
    fun everythingIsShownADayAtATimeAndCountsAsSeenOnceOnScreen() = runTest {
        events.add(event("late", porch, 3 * 86_400 + 120, Detection.Motion))
        val log = log()
        assertEquals(listOf("late", "parcel", "visitor", "old"), log.shown())
        assertEquals(log.shown(), log.state.value.days.flatMap { it.happenings }.flatMap { it.events }.map { it.id })
        // Three days apart, whatever the time zone.
        assertEquals("old", log.state.value.days.last().happenings.single().latest.id)
        assertTrue(events.unseenCount > 0)
        log.seen()
        assertEquals(0, events.unseenCount)
    }

    @Test
    fun filtersNarrowWhatsShown() = runTest {
        val log = log()
        log.showCamera(door)
        assertEquals(listOf("visitor", "old"), log.shown())
        log.showKind(Detection.Person)
        assertEquals(listOf("visitor"), log.shown())
        log.showCamera(null)
        assertEquals(listOf("parcel", "visitor"), log.shown())
    }

    @Test
    fun choosingAKindAgainShowsEveryKind() = runTest {
        val log = log()
        log.showKind(Detection.Person)
        log.showKind(Detection.Person)
        assertNull(log.state.value.filters.kind)
        assertEquals(3, log.shown().size)
    }

    @Test
    fun aKindThatMatchesNothingIsDroppedBeforeTheCamera() = runTest {
        val log = log()
        log.showCamera(porch)
        log.showKind(Detection.Motion)
        assertEquals(EventFilters(camera = porch), log.state.value.filters)
        assertEquals(listOf("parcel"), log.shown())
    }

    @Test
    fun removingTheLastEventOfAFilterDropsIt() = runTest {
        val log = log()
        log.showCamera(porch)
        log.remove(log.state.value.shown.single())
        assertEquals(EventFilters(), log.state.value.filters)
        assertEquals(listOf("visitor", "old"), log.shown())
    }

    @Test
    fun clearingTakesOnlyWhatsShown() = runTest {
        val log = log()
        log.showCamera(door)
        val removed = assertNotNull(log.clearShown())
        assertEquals(listOf("visitor", "old"), removed.map { it.id })
        assertEquals(listOf("parcel"), events.events.value.map { it.id })
    }

    @Test
    fun removingARowTakesAllItStandsFor() = runTest {
        events.add(event("visitor again", door, 3 * 86_400 + 120, Detection.Person))
        val log = log()
        val row = log.state.value.days.first().happenings.first { it.camera == door }
        assertEquals(listOf("visitor again", "visitor"), row.events.map { it.id })

        assertEquals(2, log.remove(row)?.size)
        assertEquals(listOf("parcel", "old"), log.shown())
    }

    @Test
    fun knowsWhichEventsWereRecorded() = runTest {
        footage.segments.value = listOf(FootageSegment(door, epoch + (3 * 86_400 - 10).seconds, 60.seconds, 1))
        val log = log()
        suspend fun recorded(id: String) = log.isRecorded(log.state.value.shown.first { it.id == id }).first()
        assertTrue(recorded("visitor"))
        assertFalse(recorded("old"))
        assertFalse(recorded("parcel"))
    }

    @Test
    fun noEventCountsAsRecordedWhenRecordingsCannotBeRead() = runTest {
        footage.unreadable = true
        val log = log()
        assertFalse(log.isRecorded(log.state.value.shown.first()).first())
    }

    @Test
    fun undoingARemovalPutsTheEventsBackAndKeepsTheirClips() = runTest {
        val log = log()
        val removed = assertNotNull(log.clearShown())
        log.settle(removed, undone = true)
        assertEquals(listOf("parcel", "visitor", "old"), log.shown())
        assertEquals(emptyList(), media.deleted)
    }

    @Test
    fun aRemovalLeftAloneTakesTheClipsToo() = runTest {
        val log = log()
        val removed = assertNotNull(log.clearShown())
        log.settle(removed, undone = false)
        assertEquals(emptyList(), log.shown())
        assertEquals(listOf("visitor.mp4"), media.deleted)
    }

    @Test
    fun aRemovalIsSettledAfterTheScreenHasGone() = runTest {
        val log = log()
        val removed = assertNotNull(log.clearShown())
        // Back, with the offer to undo still showing.
        log.viewModelScope.cancel()
        log.settle(removed, undone = false)
        assertEquals(listOf("visitor.mp4"), media.deleted)
    }

    @Test
    fun savedFiltersComeBack() = runTest {
        val log = log()
        log.restoreFilters(EventFilters(door, Detection.Person))
        assertEquals(listOf("visitor"), log.shown())
    }

    @Test
    fun aPictureThatCantBeSavedIsNoPlace() = runTest {
        // The event has no picture to save.
        assertNull(log().save(events.events.value.first()))
    }
}
