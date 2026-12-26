package io.github.tiper.vigil.feature.cameras.list

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraFeed
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FeedFailure
import io.github.tiper.vigil.domain.model.GridLayout
import io.github.tiper.vigil.domain.model.StreamSource
import io.github.tiper.vigil.domain.usecase.DeleteCameraUseCase
import io.github.tiper.vigil.domain.usecase.HearsSoundUseCase
import io.github.tiper.vigil.domain.usecase.MoveCameraUseCase
import io.github.tiper.vigil.domain.usecase.MoveGroupUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraFeedUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraWallUseCase
import io.github.tiper.vigil.domain.usecase.ObserveMotionEventsUseCase
import io.github.tiper.vigil.domain.usecase.ObservePreviewStatsUseCase
import io.github.tiper.vigil.domain.usecase.SelectGroupUseCase
import io.github.tiper.vigil.domain.usecase.SetGridLayoutUseCase
import io.github.tiper.vigil.domain.usecase.SetSoundAlertsUseCase
import io.github.tiper.vigil.feature.cameras.ChangeFailure
import io.github.tiper.vigil.testing.FakeCameras
import io.github.tiper.vigil.testing.FakeFeeds
import io.github.tiper.vigil.testing.FakeMotionEvents
import io.github.tiper.vigil.testing.FakeSettings
import io.github.tiper.vigil.testing.FakeSound
import io.github.tiper.vigil.testing.camera
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class CameraListViewModelTest {
    private val porch = Camera(CameraId("porch"), "Porch", StreamSource.Rtsp("rtsp://192.168.1.10/live"))
    private val cameras = FakeCameras(porch)
    private val settings = FakeSettings()

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun list(feeds: FakeFeeds = FakeFeeds()) = CameraListViewModel(
        observeCameraWall = ObserveCameraWallUseCase(cameras, settings),
        observeCameraFeed = ObserveCameraFeedUseCase(feeds),
        deleteCamera = DeleteCameraUseCase(cameras),
        moveCamera = MoveCameraUseCase(cameras),
        setGridLayout = SetGridLayoutUseCase(settings),
        selectGroup = SelectGroupUseCase(settings),
        moveGroup = MoveGroupUseCase(cameras, settings),
        observePreviewStats = ObservePreviewStatsUseCase(feeds, settings),
        observeEvents = ObserveMotionEventsUseCase(FakeMotionEvents()),
        hearsSound = HearsSoundUseCase(FakeSound(isAvailable = false)),
        setSoundAlerts = SetSoundAlertsUseCase(settings),
    )

    @Test
    fun theNetworksOutOfReachFollowTheFeedsOnScreen() = runTest {
        val feed = MutableStateFlow<CameraFeed>(CameraFeed.Failed(FeedFailure.Unreachable, network = "192.168.1.x"))
        val viewModel = list(FakeFeeds(feed = feed))
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.networksOutOfReach.collect {} }
        assertEquals(emptyList(), viewModel.networksOutOfReach.value)

        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.feed(porch).collect {} }
        assertEquals(listOf("192.168.1.x"), viewModel.networksOutOfReach.value)

        feed.value = CameraFeed.Frame(byteArrayOf())
        assertEquals(emptyList(), viewModel.networksOutOfReach.value)
    }

    @Test
    fun aChangeThatFailsSaysSoAndCanBeTriedAgain() = runTest {
        val garden = camera("garden")
        cameras.cameras.value = listOf(porch.copy(group = "Front"), garden.copy(group = "Back"))
        val viewModel = list()
        val failures = mutableListOf<ChangeFailure>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.failures.toList(failures) }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.state.collect {} }
        viewModel.state.first { it is CameraListUiState.Loaded }
        var putBack = 0
        val changes = listOf(
            ChangeFailure.NotSaved to { viewModel.move(porch.id, MoveCameraUseCase.Direction.Later) },
            ChangeFailure.NotSaved to { viewModel.place(porch.id, 1) { putBack++ } },
            ChangeFailure.NotSaved to { viewModel.placeGroup("Back", 0) { putBack++ } },
            ChangeFailure.NotSaved to { viewModel.setSoundAlerts(porch, on = true) },
            ChangeFailure.NotSaved to { viewModel.setLayout(GridLayout.entries.last()) },
            ChangeFailure.NotSaved to { viewModel.selectGroup("Front") },
            ChangeFailure.NotDeleted to { viewModel.delete(porch.id) },
        )

        cameras.failing = true
        settings.failing = true
        changes.forEach { (_, change) -> change() }
        assertEquals(changes.map { (failure, _) -> failure }, failures)
        assertEquals(2, putBack)

        cameras.failing = false
        settings.failing = false
        changes.forEach { (_, change) -> change() }
        assertEquals(changes.size, failures.size)
        assertEquals(2, putBack)
        assertEquals(listOf(garden.id), cameras.cameras.value.map { it.id })
    }
}
