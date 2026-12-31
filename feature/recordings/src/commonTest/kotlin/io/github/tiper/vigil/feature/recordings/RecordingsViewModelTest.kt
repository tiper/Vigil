package io.github.tiper.vigil.feature.recordings

import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageItem
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.domain.usecase.DeleteFootageUseCase
import io.github.tiper.vigil.domain.usecase.ExportFootageUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraUseCase
import io.github.tiper.vigil.domain.usecase.ObserveFootageUseCase
import io.github.tiper.vigil.domain.usecase.ObserveMotionEventsUseCase
import io.github.tiper.vigil.domain.usecase.ReadFootageUseCase
import io.github.tiper.vigil.domain.usecase.RecordingResult
import io.github.tiper.vigil.domain.usecase.RecordingResults
import io.github.tiper.vigil.testing.FakeCameras
import io.github.tiper.vigil.testing.FakeFootage
import io.github.tiper.vigil.testing.FakeMedia
import io.github.tiper.vigil.testing.FakeUnsavedRecordings
import io.github.tiper.vigil.testing.FakeMotionEvents
import io.github.tiper.vigil.testing.camera
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalTime::class, ExperimentalCoroutinesApi::class)
class RecordingsViewModelTest {
    private val epoch = Instant.fromEpochSeconds(1_800_000_000)
    private val door = CameraId("door")
    private val footage = FakeFootage().apply { segments.value = listOf(FootageSegment(door, epoch, 60.seconds, 1)) }

    private val results = RecordingResults()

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
    private fun TestScope.recordings(openAt: Instant? = null): RecordingsViewModel {
        val viewModel = RecordingsViewModel(
            cameraId = door,
            at = openAt,
            observeCamera = ObserveCameraUseCase(FakeCameras(camera("door"))),
            observeFootage = ObserveFootageUseCase(footage),
            observeEvents = ObserveMotionEventsUseCase(events),
            readFootage = ReadFootageUseCase(footage),
            exportFootage = ExportFootageUseCase(footage, FakeMedia(), results),
            deleteFootage = DeleteFootageUseCase(footage, FakeUnsavedRecordings()),
            results = results,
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
    fun recordingsThatCannotBeLookedUpAreNotTakenForNone() = runTest {
        footage.unreadable = true
        val timeline = assertNotNull(recordings().state.value.timeline)
        assertTrue(timeline.isUnreadable)
    }

    @Test
    fun onlyTheCameraWhoseRecordingsCannotBeLookedUpSaysSo() = runTest {
        footage.unreadableCameras += CameraId("porch")
        assertFalse(assertNotNull(recordings().state.value.timeline).isUnreadable)
        footage.unreadableCameras += door
        assertTrue(assertNotNull(recordings().state.value.timeline).isUnreadable)
    }

    @Test
    fun aMomentThatCannotBeReadIsSaidUntilAnotherIsShown() = runTest {
        footage.items = flow { error("Can't open the file") }
        val recordings = recordings()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect {} }
        assertTrue(recordings.isUnreadable.value)

        footage.items = flowOf(FootageItem.Picture(10.seconds, ByteArray(1)))
        recordings.seek(at(10))
        assertFalse(recordings.isUnreadable.value)
    }

    @Test
    fun deleteAllTakesAwayThatAMomentCannotBeRead() = runTest {
        footage.items = flow { error("Can't open the file") }
        val recordings = recordings()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect {} }
        assertTrue(recordings.isUnreadable.value)

        recordings.deleteAll()
        assertFalse(recordings.isUnreadable.value)
    }

    @Test
    fun goingFromOneUnreadableMomentToAnotherSaysSoThroughout() = saysSoThroughout(
        flow {
            delay(10.milliseconds)
            error("Can't open the file")
        },
    )

    @Test
    fun goingAboutPastWhereARecordingFailsSaysSoThroughout() = saysSoThroughout(
        flow {
            emit(FootageItem.Picture(Duration.ZERO, ByteArray(1)))
            delay(10.milliseconds)
            error("Can't read on")
        },
    )

    private fun saysSoThroughout(items: Flow<FootageItem>) = runTest {
        footage.items = items
        val recordings = recordings()
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val said = mutableListOf<Boolean>()
        backgroundScope.launch(dispatcher) { recordings.isUnreadable.collect { said += it } }
        backgroundScope.launch(dispatcher) { recordings.picture.collect {} }
        advanceTimeBy(20.milliseconds)
        recordings.seek(at(10))
        advanceTimeBy(20.milliseconds)
        assertEquals(listOf(false, true), said)
    }

    @Test
    fun playingWhatCannotBeReadPausesAndSaysSo() = runTest {
        footage.items = flow { error("Can't open the file") }
        val recordings = recordings(openAt = at(20))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect {} }
        assertFalse(recordings.state.value.playing)
        assertTrue(recordings.isUnreadable.value)
    }

    @Test
    fun playingToWhereARecordingBreaksOffPausesOnItsLastPicture() = runTest {
        footage.items = flow {
            emit(FootageItem.Picture(20.seconds, ByteArray(1)))
            error("Can't read on")
        }
        val recordings = recordings(openAt = at(20))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect {} }
        assertFalse(recordings.state.value.playing)
        assertEquals(at(20), recordings.position.value)
        assertFalse(recordings.isUnreadable.value)
    }

    @Test
    fun opensOnAPictureWhenRecordingHasOnlyJustGoneOn() = runTest {
        footage.segments.value += FootageSegment(door, at(600), 4.seconds, 1)
        assertEquals(at(600), recordings().position.value)
    }

    @Test
    fun opensOnAPictureWhenRecordingStartsJustAsItOpens() = opensOnAPictureOnceRecordingGoesOn(earlier = emptyList())

    @Test
    fun opensOnAPictureWhenRecordingStartsAgainJustAsItOpens() = opensOnAPictureOnceRecordingGoesOn(earlier = footage.segments.value)

    /** A recording's first piece is listed alone, so it lasts no time at all until a second more is written. */
    private fun opensOnAPictureOnceRecordingGoesOn(earlier: List<FootageSegment>) = runTest {
        footage.segments.value = earlier + FootageSegment(door, at(600), Duration.ZERO, 1)
        footage.items = flow {
            emit(FootageItem.Picture(Duration.ZERO, ByteArray(1)))
            awaitCancellation()
        }
        val recordings = recordings()
        val pictures = mutableListOf<CameraFeed>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect { pictures += it } }
        assertNull(recordings.position.value)

        footage.segments.value = earlier + FootageSegment(door, at(600), 1.seconds, 1)
        assertEquals(at(600), recordings.position.value)
        assertEquals(1, pictures.size)
    }

    @Test
    fun opensOnAPictureWhenRecordingStartsAgainRightAfterOneThatLastedNoTime() = runTest {
        // A camera that reconnected at once: its last recording stopped after its first piece, and the next one has only that so far.
        val stopped = FootageSegment(door, at(600), Duration.ZERO, 1)
        footage.segments.value = listOf(stopped, FootageSegment(door, at(601), Duration.ZERO, 1))
        footage.items = flow {
            emit(FootageItem.Picture(Duration.ZERO, ByteArray(1)))
            awaitCancellation()
        }
        val recordings = recordings()
        val pictures = mutableListOf<CameraFeed>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect { pictures += it } }
        assertNull(recordings.position.value)

        footage.segments.value = listOf(stopped, FootageSegment(door, at(601), 1.seconds, 1))
        assertEquals(at(601), recordings.position.value)
        assertEquals(1, pictures.size)
    }

    @Test
    fun opensAtAnEventOnceTheRecordingItWasInGoesOn() = runTest {
        // Motion noted just after recording started, before a second of it was written.
        footage.segments.value = listOf(FootageSegment(door, at(600), Duration.ZERO, 1))
        footage.items = flow {
            emit(FootageItem.Picture(Duration.ZERO, ByteArray(1)))
            awaitCancellation()
        }
        val recordings = recordings(openAt = at(600))
        val pictures = mutableListOf<CameraFeed>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect { pictures += it } }
        assertNull(recordings.position.value)

        footage.segments.value = listOf(FootageSegment(door, at(600), 1.seconds, 1))
        assertEquals(at(600), recordings.position.value)
        assertTrue(recordings.state.value.playing)
        assertEquals(1, pictures.size)
    }

    @Test
    fun opensAtTheEventAgainOnceARecordingAfterDeleteAllGoesOn() = runTest {
        footage.items = flow {
            emit(FootageItem.Picture(Duration.ZERO, ByteArray(1)))
            awaitCancellation()
        }
        val recordings = recordings(openAt = at(20))
        val pictures = mutableListOf<CameraFeed>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect { pictures += it } }
        recordings.deleteAll()
        pictures.clear()

        footage.segments.value = listOf(FootageSegment(door, at(600), Duration.ZERO, 1))
        assertNull(recordings.position.value)

        footage.segments.value = listOf(FootageSegment(door, at(600), 1.seconds, 1))
        assertEquals(at(600), recordings.position.value)
        assertTrue(recordings.state.value.playing)
        assertEquals(1, pictures.size)
    }

    @Test
    fun opensAtAnEventAfterTheFootageOnItsLastPicture() = runTest {
        footage.items = flowOf(FootageItem.Picture(Duration.ZERO, ByteArray(1)))
        val recordings = recordings(openAt = at(70))
        val pictures = mutableListOf<CameraFeed>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect { pictures += it } }

        assertEquals(at(60) - 1.milliseconds, recordings.position.value)
        assertFalse(recordings.state.value.playing)
        assertEquals(listOf(60.seconds - 1.milliseconds), footage.reads)
        assertEquals(1, pictures.size)
    }

    @Test
    fun playsAnEventAfterTheFootageOnceTheRecordingItIsInIsWritten() = runTest {
        // Recording all the time, the event can be in footage the recording isn't written up to yet.
        footage.items = flow {
            emit(FootageItem.Picture(Duration.ZERO, ByteArray(1)))
            awaitCancellation()
        }
        val recordings = recordings(openAt = at(70))
        val pictures = mutableListOf<CameraFeed>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect { pictures += it } }
        assertEquals(at(60) - 1.milliseconds, recordings.position.value)

        footage.segments.value += FootageSegment(door, at(60), Duration.ZERO, 1)
        assertEquals(at(60) - 1.milliseconds, recordings.position.value)
        assertEquals(1, pictures.size)
        assertEquals(listOf(60.seconds - 1.milliseconds), footage.reads)

        footage.segments.value = footage.segments.value.dropLast(1) + FootageSegment(door, at(60), 11.seconds, 1)
        assertEquals(at(67), recordings.position.value)
        assertTrue(recordings.state.value.playing)
    }

    @Test
    fun anEventAfterTheFootageWaitsForTheRecordingToReachTheEventItself() = runTest {
        // Played from just before the event as soon as that's written, it would catch up with the writing and stop there.
        footage.segments.value = listOf(FootageSegment(door, epoch, 66.seconds, 1))
        footage.items = flow {
            emit(FootageItem.Picture(Duration.ZERO, ByteArray(1)))
            awaitCancellation()
        }
        val recordings = recordings(openAt = at(70))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect {} }

        footage.segments.value = listOf(FootageSegment(door, epoch, 67.1.seconds, 1))
        assertEquals(at(66) - 1.milliseconds, recordings.position.value)
        footage.reads.clear()

        footage.segments.value = listOf(FootageSegment(door, epoch, 71.seconds, 1))
        assertEquals(67.seconds, footage.reads.firstOrNull())
        assertTrue(recordings.state.value.playing)
    }

    @Test
    fun opensAtAnEventBeingRecordedOnTheLastPictureUntilTheEventItselfIsWritten() = runTest {
        // Written up to less than a second past 3 s before the event, as when it's opened while the motion goes on.
        footage.segments.value = listOf(FootageSegment(door, epoch, 67.5.seconds, 1))
        footage.items = flow {
            emit(FootageItem.Picture(Duration.ZERO, ByteArray(1)))
            awaitCancellation()
        }
        val recordings = recordings(openAt = at(70))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect {} }
        assertEquals(at(67) + 499.milliseconds, recordings.position.value)
        assertFalse(recordings.state.value.playing)

        footage.segments.value = listOf(FootageSegment(door, epoch, 71.seconds, 1))
        assertEquals(at(67), recordings.position.value)
        assertTrue(recordings.state.value.playing)
    }

    @Test
    fun anEventAfterTheFootageStillPlaysAfterLeavingAndComingBackWhileItWaits() = runTest {
        footage.items = flow {
            emit(FootageItem.Picture(Duration.ZERO, ByteArray(1)))
            awaitCancellation()
        }
        val recordings = recordings(openAt = at(70))
        val away = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect {} }
        away.cancel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect {} }

        footage.segments.value += FootageSegment(door, at(60), 11.seconds, 1)
        assertEquals(at(67), recordings.position.value)
        assertTrue(recordings.state.value.playing)
    }

    @Test
    fun anEventAfterTheFootagePlaysAtTheSpeedChosenWhileItWaits() = runTest {
        val recordings = recordings(openAt = at(70))
        recordings.cycleSpeed()

        footage.segments.value += FootageSegment(door, at(60), 11.seconds, 1)
        assertEquals(at(67), recordings.position.value)
        assertEquals(2, recordings.state.value.speed)
    }

    @Test
    fun anEventAfterTheFootageDoesNotTakeOverOnceSomethingElseIsAskedFor() = runTest {
        footage.items = flow {
            emit(FootageItem.Picture(Duration.ZERO, ByteArray(1)))
            awaitCancellation()
        }
        val recordings = recordings(openAt = at(70))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect {} }
        recordings.seek(at(30))

        footage.segments.value += FootageSegment(door, at(60), 11.seconds, 1)
        assertEquals(at(30), recordings.position.value)
        assertFalse(recordings.state.value.playing)
    }

    @Test
    fun opensAtAnEventAfterTheFootageOnItsLastPictureWhileTheNewestRecordingLastsNoTime() = runTest {
        // A recording that stopped after its first piece lasts no time for good.
        footage.segments.value += FootageSegment(door, at(600), Duration.ZERO, 1)
        footage.items = flowOf(FootageItem.Picture(Duration.ZERO, ByteArray(1)))
        val recordings = recordings(openAt = at(70))
        val pictures = mutableListOf<CameraFeed>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect { pictures += it } }

        assertEquals(at(60) - 1.milliseconds, recordings.position.value)
        assertFalse(recordings.state.value.playing)
        assertEquals(listOf(60.seconds - 1.milliseconds), footage.reads)
        assertEquals(1, pictures.size)
    }

    @Test
    fun opensAtAnEventWhileTheNewestRecordingLastsNoTime() = runTest {
        footage.segments.value += FootageSegment(door, at(600), Duration.ZERO, 1)
        assertEquals(at(17), recordings(openAt = at(20)).position.value)
    }

    @Test
    fun opensPlayingJustBeforeTheEventItWasAskedFor() = runTest {
        val recordings = recordings(openAt = at(20))
        assertEquals(at(17), recordings.position.value)
        assertTrue(recordings.state.value.playing)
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
    fun scrubbingBackToWherePlayingStartedBeforeThePictureCatchesUpGoesOnPlaying() = runTest {
        footage.items = flow {
            emit(FootageItem.Picture(17.seconds, ByteArray(1)))
            delay(10.milliseconds)
            emit(FootageItem.Picture(18.seconds, ByteArray(1)))
            awaitCancellation()
        }
        val recordings = recordings(openAt = at(20))
        // Behind, as a picture read on another thread is: it only sees where playback has ended up.
        backgroundScope.launch(StandardTestDispatcher(testScheduler)) { recordings.picture.collect {} }
        runCurrent()

        recordings.scrub(at(17))
        recordings.endScrub()
        advanceTimeBy(20.milliseconds)
        assertEquals(at(18), recordings.position.value)
    }

    @Test
    fun seekingBackToWherePlayingStartedPlaysFromThereAgain() = runTest {
        footage.items = flow {
            emit(FootageItem.Picture(17.seconds, ByteArray(1)))
            delay(10.milliseconds)
            emit(FootageItem.Picture(18.seconds, ByteArray(1)))
            awaitCancellation()
        }
        val recordings = recordings(openAt = at(20))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect {} }
        advanceTimeBy(20.milliseconds)
        assertEquals(at(18), recordings.position.value)

        recordings.seek(at(17))
        advanceTimeBy(20.milliseconds)
        assertEquals(listOf(17.seconds, 17.seconds), footage.reads)
        assertEquals(at(18), recordings.position.value)
    }

    @Test
    fun comingBackGoesOnFromWhereItHadGotTo() = runTest {
        footage.items = flow {
            emit(FootageItem.Picture(30.seconds, ByteArray(1)))
            awaitCancellation()
        }
        val recordings = recordings(openAt = at(20))
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        backgroundScope.launch(dispatcher) { recordings.picture.collect {} }.cancel()
        assertEquals(at(30), recordings.position.value)

        backgroundScope.launch(dispatcher) { recordings.picture.collect {} }
        assertEquals(listOf(17.seconds, 30.seconds), footage.reads)
    }

    @Test
    fun onlyPlayingFollowsARecordingAsItIsWritten() = runTest {
        footage.items = flow {
            emit(FootageItem.Picture(50.seconds, ByteArray(1)))
            awaitCancellation()
        }
        val recordings = recordings()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect {} }
        assertEquals(listOf(false), footage.follows, "still")

        recordings.toggle()
        assertEquals(listOf(false, true), footage.follows, "playing")

        recordings.save(30.seconds, at(10))
        assertEquals(listOf(false, true, false), footage.follows, "saved")
    }

    @Test
    fun playingThatCaughtUpGoesOnIntoTheNextSegmentBeforeTheScreenHasSeenIt() = runTest {
        // The main thread is busy: what's recorded reaches the timeline on screen only once it gets to it.
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val next = FootageSegment(door, at(60), 1.seconds, 1)
        var followed = 0
        footage.items = flow {
            when {
                !footage.follows.last() -> emit(FootageItem.Picture(50.seconds, ByteArray(1)))
                // The recorder lists the next segment, then finishes the one followed.
                followed++ == 0 -> {
                    emit(FootageItem.Picture(59.seconds, ByteArray(1)))
                    footage.segments.value += next
                    return@flow
                }
            }
            awaitCancellation()
        }
        val recordings = recordings()
        runCurrent()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect {} }

        recordings.toggle()
        runCurrent()
        assertEquals(listOf(false, true, true), footage.follows, "the next segment is read too")
        assertTrue(recordings.state.value.playing)
    }

    @Test
    fun aClipAskedForNearTheEndIsTheLastOfTheFootage() = runTest {
        val recordings = recordings()
        recordings.seek(at(55))
        recordings.save(30.seconds, recordings.position.value!!)
        recordings.seek(at(10))
        recordings.save(30.seconds, recordings.position.value!!)
        recordings.save(5.minutes, recordings.position.value!!)
        assertEquals(listOf(30.seconds, 10.seconds, 0.seconds), footage.reads)
    }

    @Test
    fun aClipNearTheEndOfAnEarlierStretchIsTheLastOfThatStretch() = runTest {
        footage.segments.value += FootageSegment(door, at(600), 60.seconds, 1)
        val recordings = recordings()
        recordings.seek(at(55))
        recordings.save(30.seconds, recordings.position.value!!)
        assertEquals(listOf(30.seconds), footage.reads)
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

    /** The door's footage as one segment still being recorded, [seconds] long so far. */
    private fun recordingFor(seconds: Int) {
        footage.segments.value = listOf(FootageSegment(door, epoch, seconds.seconds, 1, isRecording = true))
    }

    @Test
    fun playingThatHasCaughtUpWithTheRecordingGoesNoFasterThanItIsRecorded() = runTest {
        recordingFor(60)
        val recordings = recordings()
        repeat(2) { recordings.cycleSpeed() }
        recordings.toggle()
        assertFalse(recordings.isCaughtUp(recordings.position.value), "ten seconds short of the end")

        recordings.seek(at(60))
        assertTrue(recordings.isCaughtUp(recordings.position.value))
        assertEquals(4, recordings.state.value.speed, "the speed chosen is kept")
    }

    @Test
    fun seekingBackAfterCatchingUpGoesAtTheSpeedChosenAgain() = runTest {
        recordingFor(60)
        val recordings = recordings()
        repeat(2) { recordings.cycleSpeed() }
        recordings.toggle()
        recordings.seek(at(60))

        recordings.seek(at(30))
        assertFalse(recordings.isCaughtUp(recordings.position.value))
        assertEquals(4, recordings.state.value.speed)
    }

    @Test
    fun theEndOfTheRecordingIsNotCaughtUpWithWhileStill() = runTest {
        recordingFor(60)
        val recordings = recordings()
        recordings.seek(at(60))
        assertFalse(recordings.isCaughtUp(recordings.position.value))
    }

    @Test
    fun playingCatchesUpWithMoreOfTheRecordingAsItIsWritten() = runTest {
        recordingFor(60)
        val recordings = recordings()
        recordings.toggle()
        recordings.seek(at(60))
        assertTrue(recordings.isCaughtUp(recordings.position.value))

        recordingFor(70)
        assertFalse(recordings.isCaughtUp(recordings.position.value), "ten seconds more were written")
    }

    @Test
    fun theEndOfFinishedFootageIsNotCaughtUpWith() = runTest {
        val recordings = recordings()
        repeat(2) { recordings.cycleSpeed() }
        recordings.toggle()
        // Playing runs out here at the speed chosen, with nothing more coming to wait for.
        recordings.seek(at(60))
        assertFalse(recordings.isCaughtUp(recordings.position.value))
    }

    @Test
    fun playingIsNoLongerCaughtUpOnceTheRecordingIsFinished() = runTest {
        recordingFor(60)
        val recordings = recordings()
        recordings.toggle()
        recordings.seek(at(60))
        assertTrue(recordings.isCaughtUp(recordings.position.value))

        footage.segments.value = listOf(FootageSegment(door, epoch, 60.seconds, 1))
        assertFalse(recordings.isCaughtUp(recordings.position.value))
    }

    @Test
    fun playingIsCaughtUpWhenTheNextSegmentHasJustBegun() = runTest {
        // Pieces that arrive together can leave the segment it follows ending as it begins, or, cut to whole
        // milliseconds, just after.
        fun justBegun(overlap: Duration) {
            footage.segments.value = listOf(
                FootageSegment(door, epoch, 60.seconds + overlap, 1),
                FootageSegment(door, at(60), Duration.ZERO, 1, isRecording = true),
            )
        }
        justBegun(Duration.ZERO)
        val recordings = recordings()
        recordings.toggle()
        recordings.seek(at(60))
        assertTrue(recordings.isCaughtUp(recordings.position.value), "ending as it begins")

        justBegun(1.milliseconds)
        assertTrue(recordings.isCaughtUp(recordings.position.value), "ending just after")
    }

    @Test
    fun deletingTakesTheFootageAway() = runTest {
        val recordings = recordings()
        recordings.deleteAll()
        assertNull(recordings.position.value)
        assertEquals(emptyList(), footage.segments.value)
    }

    @Test
    fun whatWasPlayingDoesNotMoveOnAfterDeleteAll() = runTest {
        footage.items = flow {
            emit(FootageItem.Picture(17.seconds, ByteArray(1)))
            delay(10.milliseconds)
            emit(FootageItem.Picture(18.seconds, ByteArray(1)))
            awaitCancellation()
        }
        val recordings = recordings(openAt = at(20))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { recordings.picture.collect {} }
        recordings.deleteAll()
        advanceTimeBy(20.milliseconds)
        assertNull(recordings.position.value)
    }

    @Test
    fun deletingOpensWhatsStillBeingRecorded() = runTest {
        val going = FootageSegment(door, at(600), 4.seconds, 1, isRecording = true)
        val recordings = recordings()
        footage.segments.value += going
        recordings.deleteAll()
        assertEquals(listOf(going), footage.segments.value)
        assertEquals(at(600), recordings.position.value)
    }

    @Test
    fun aDeleteThatFailsIsSaid() = runTest {
        val recordings = recordings()
        footage.failing = true
        recordings.deleteAll()
        assertEquals(1, footage.segments.value.size)
        assertEquals(RecordingResult.NotDeleted, withTimeoutOrNull(1.seconds) { results.results.first() })
    }

    @Test
    fun aDeleteOfRecordingsThatCannotBeLookedUpIsSaid() = runTest {
        val recordings = recordings()
        footage.unreadableCameras += door
        recordings.deleteAll()
        assertEquals(RecordingResult.NotDeleted, withTimeoutOrNull(1.seconds) { results.results.first() })
    }

    @Test
    fun aDeleteWhileNoRecordingsCanBeLookedUpIsSaid() = runTest {
        val recordings = recordings()
        footage.unreadable = true
        recordings.deleteAll()
        assertEquals(RecordingResult.NotDeleted, withTimeoutOrNull(1.seconds) { results.results.first() })
    }

    @Test
    fun aDeleteThatFailsLeavesTheScreenWhereItWas() = runTest {
        val recordings = recordings()
        val before = assertNotNull(recordings.position.value)
        footage.failing = true
        recordings.deleteAll()
        assertEquals(before, recordings.position.value)
        recordings.toggle()
        assertTrue(recordings.state.value.playing)
    }
}
