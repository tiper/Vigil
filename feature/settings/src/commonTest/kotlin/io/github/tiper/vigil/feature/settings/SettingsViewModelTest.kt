package io.github.tiper.vigil.feature.settings

import io.github.tiper.vigil.domain.diagnostics.Diagnostics
import io.github.tiper.vigil.domain.lock.AppLock
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageRetention
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.model.QuietHours
import io.github.tiper.vigil.domain.model.ViewSettings
import io.github.tiper.vigil.domain.repository.AppLockRepository
import io.github.tiper.vigil.domain.repository.CameraBackupRepository
import io.github.tiper.vigil.domain.repository.InvalidBackupException
import io.github.tiper.vigil.domain.usecase.DeleteFootageUseCase
import io.github.tiper.vigil.domain.usecase.ExportCamerasUseCase
import io.github.tiper.vigil.domain.usecase.ImportCamerasUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraWallUseCase
import io.github.tiper.vigil.domain.usecase.ObserveFootageSizeUseCase
import io.github.tiper.vigil.domain.usecase.RecordingSupportUseCase
import io.github.tiper.vigil.domain.usecase.RetentionDeletesUseCase
import io.github.tiper.vigil.domain.usecase.SetFootageRetentionUseCase
import io.github.tiper.vigil.domain.usecase.SetQuietHoursUseCase
import io.github.tiper.vigil.domain.usecase.SetShowStreamStatsUseCase
import io.github.tiper.vigil.domain.usecase.SetWatchInBackgroundUseCase
import io.github.tiper.vigil.testing.FakeCameras
import io.github.tiper.vigil.testing.FakeFootage
import io.github.tiper.vigil.testing.FakeSettings
import io.github.tiper.vigil.testing.FakeUnsavedRecordings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeoutOrNull

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTime::class)
class SettingsViewModelTest {
    private val cameras = FakeCameras()
    private val settings = FakeSettings()
    private val footage = FakeFootage().apply {
        segments.value = listOf(FootageSegment(CameraId("a"), Clock.System.now() - 5.days, 2.minutes, bytes = 1))
    }
    private val unsaved = FakeUnsavedRecordings(bytes = 2)
    private val viewModel by lazy { settingsViewModel(cameras, settings, footage, unsaved) }

    private val kept get() = settings.state.value.retention

    private val fewerDays = FootageRetention(maxDays = 3)

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun recordingsThatCouldNotBeSavedCountAndAreDeletedToo() = runTest {
        assertEquals(3, viewModel.state.first { it.footage?.bytes != null }.footage?.bytes)
        assertTrue(viewModel.deleteFootage())
        assertEquals(0, viewModel.state.first { it.footage?.bytes != 3L }.footage?.bytes)
    }

    @Test
    fun recordingsThatCannotBeReadLeaveTheirSizeUnknown() = runTest {
        footage.unreadable = true
        val state = viewModel.state.first { !it.isLoading }
        assertNull(state.footage?.bytes)
    }

    @Test
    fun recordingsThatCannotBeDeletedStillCountAndHoldUpNoOthers() = runTest {
        footage.failing = true
        assertFalse(viewModel.deleteFootage())
        assertEquals(1, viewModel.state.first { it.footage?.bytes != null }.footage?.bytes)
    }

    @Test
    fun recordingsThatCannotBeLookedUpAreSaidNotDeletedAndHoldUpNoOthers() = runTest {
        footage.unreadableCameras += CameraId("b")
        assertFalse(viewModel.deleteFootage())
        assertEquals(0, viewModel.state.first { it.footage?.bytes != null }.footage?.bytes)
    }

    private fun importing(failure: Exception) = settingsViewModel(
        cameras, settings, footage, unsaved,
        backup = object : CameraBackupRepository by NoBackup {
            override suspend fun import(backup: String) = throw failure
        },
    )

    @Test
    fun camerasThatCannotBeSavedAreNotedForTheLog() = runTest {
        assertTrue(importing(IllegalStateException("/Users/garden/cameras.tmp")).restore("").isFailure)
        assertTrue(Diagnostics.recent.any { "Cameras not imported: IllegalStateException" in it })
        assertFalse(Diagnostics.recent.any { "/Users/garden" in it })
    }

    @Test
    fun aFileThatIsNotACameraListStaysOutOfTheLog() = runTest {
        val restored = importing(InvalidBackupException("JSON input: Back garden")).restore("")
        assertIs<InvalidBackupException>(restored.exceptionOrNull())
        assertFalse(Diagnostics.recent.any { "Back garden" in it })
    }

    @Test
    fun keepingMoreIsDoneAtOnce() = runTest {
        viewModel.chooseRetention(FootageRetention(maxGigabytes = 50))
        assertNull(viewModel.retentionToConfirm.value)
        assertEquals(50, kept.maxGigabytes)
    }

    @Test
    fun keepingLessThanThereIsWaitsForAYes() = runTest {
        viewModel.chooseRetention(fewerDays)
        assertEquals(fewerDays, viewModel.retentionToConfirm.value)
        assertEquals(FootageRetention(), kept)

        viewModel.confirmRetention()
        assertNull(viewModel.retentionToConfirm.value)
        assertEquals(fewerDays, kept)
    }

    @Test
    fun aSettingThatCannotBeSavedSaysSoAndStaysAsItWas() = runTest {
        settings.failing = true
        val changes = listOf(
            { viewModel.showStreamStats(true) },
            { viewModel.watchInBackground(true) },
            { viewModel.quietHours(QuietHours(22 * 60, 7 * 60)) },
            { viewModel.chooseRetention(FootageRetention(maxGigabytes = 50)) },
            { viewModel.chooseRetention(fewerDays); viewModel.confirmRetention() },
        )
        changes.forEach { change ->
            change()
            assertNotNull(withTimeoutOrNull(1.seconds) { viewModel.notSaved.first() })
        }
        assertEquals(ViewSettings(), settings.state.value)
    }

    @Test
    fun aSavedSettingSaysNothing() = runTest {
        viewModel.showStreamStats(true)
        assertNull(withTimeoutOrNull(1.seconds) { viewModel.notSaved.first() })
        assertTrue(settings.state.value.showStreamStats)
    }

    @Test
    fun aNoLeavesItAsItWas() = runTest {
        viewModel.chooseRetention(fewerDays)
        viewModel.dismissRetention()
        viewModel.confirmRetention()
        assertEquals(FootageRetention(), kept)
    }
}

internal fun settingsViewModel(
    cameras: FakeCameras,
    settings: FakeSettings,
    footage: FakeFootage,
    unsaved: FakeUnsavedRecordings,
    backup: CameraBackupRepository = NoBackup,
) =
    SettingsViewModel(
        observeCameraWall = ObserveCameraWallUseCase(cameras, settings),
        setShowStreamStats = SetShowStreamStatsUseCase(settings),
        setWatchInBackground = SetWatchInBackgroundUseCase(settings),
        setQuietHours = SetQuietHoursUseCase(settings),
        exportCameras = ExportCamerasUseCase(backup),
        importCameras = ImportCamerasUseCase(backup),
        recordingSupport = RecordingSupportUseCase(footage),
        observeFootageSize = ObserveFootageSizeUseCase(footage, unsaved),
        setFootageRetention = SetFootageRetentionUseCase(settings),
        retentionDeletes = RetentionDeletesUseCase(footage, settings),
        deleteFootage = DeleteFootageUseCase(footage, unsaved),
        lock = AppLock(NoPin),
    )

private object NoPin : AppLockRepository {
    override fun observeEnabled(): Flow<Boolean> = flowOf(false)
    override suspend fun setPin(pin: String?) = Unit
    override suspend fun canRead(): Boolean = true
    override suspend fun matches(pin: String) = false
    override suspend fun failures() = 0
    override suspend fun setFailures(count: Int) = Unit
}

private object NoBackup : CameraBackupRepository {
    override suspend fun export() = ""
    override suspend fun import(backup: String) = 0
}
