package io.github.tiper.vigil.feature.recordings

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilDoesNotExist
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageItem
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.domain.usecase.DeleteFootageUseCase
import io.github.tiper.vigil.domain.usecase.ExportFootageUseCase
import io.github.tiper.vigil.domain.usecase.ObserveCameraUseCase
import io.github.tiper.vigil.domain.usecase.ObserveFootageUseCase
import io.github.tiper.vigil.domain.usecase.ObserveMotionEventsUseCase
import io.github.tiper.vigil.domain.usecase.ReadFootageUseCase
import io.github.tiper.vigil.domain.usecase.RecordingResults
import io.github.tiper.vigil.feature.recordings.resources.Res
import io.github.tiper.vigil.feature.recordings.resources.speed
import io.github.tiper.vigil.feature.recordings.resources.speed_caught_up
import io.github.tiper.vigil.testing.FakeCameras
import io.github.tiper.vigil.testing.FakeFootage
import io.github.tiper.vigil.testing.FakeMedia
import io.github.tiper.vigil.testing.FakeMotionEvents
import io.github.tiper.vigil.testing.FakeUnsavedRecordings
import io.github.tiper.vigil.testing.camera
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class, ExperimentalTime::class)
class RecordingsScreenTest {
    private val door = CameraId("door")
    private val epoch = Instant.fromEpochSeconds(1_800_000_000)
    private val footage = FakeFootage().apply { segments.value = listOf(FootageSegment(door, epoch, 60.seconds, 1)) }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun deleteAllTakesThePictureAwayUntilTheNextRecording() = runComposeUiTest {
        val playing = AtomicBoolean(false)
        footage.items = flow {
            playing.set(true)
            try {
                emit(FootageItem.Picture(Duration.ZERO, jpeg()))
                awaitCancellation()
            } finally {
                playing.set(false)
            }
        }
        val viewModel = recordings()
        setContent { RecordingsScreen(door, onEditCamera = {}, onBack = {}, viewModel = viewModel) }
        val picture = hasContentDescription("door")
        waitUntilExactlyOneExists(picture)

        // What's left is a recording that has only just started, with nothing in it to show yet.
        val started = FootageSegment(door, epoch + 600.seconds, Duration.ZERO, 1, isRecording = true)
        footage.segments.value += started
        viewModel.deleteAll()
        waitUntilDoesNotExist(picture)
        // The player stops off the main thread, so it may stop just after the picture goes.
        waitUntil { !playing.get() }

        footage.segments.value = listOf(started.copy(duration = 1.seconds))
        waitUntilExactlyOneExists(picture)
    }

    @Test
    fun theSpeedSaysPlayingGoesNoFasterOnceItHasCaughtUpWithTheRecording() = runComposeUiTest {
        footage.segments.value = listOf(FootageSegment(door, epoch, 60.seconds, 1, isRecording = true))
        footage.items = flow { awaitCancellation() }
        val viewModel = recordings()
        setContent { RecordingsScreen(door, onEditCamera = {}, onBack = {}, viewModel = viewModel) }
        repeat(2) { viewModel.cycleSpeed() }
        viewModel.toggle()
        speed(text(Res.string.speed, 4)).assertIsEnabled()

        viewModel.seek(epoch + 60.seconds)
        speed(text(Res.string.speed_caught_up)).assertIsNotEnabled()

        viewModel.seek(epoch + 30.seconds)
        speed(text(Res.string.speed, 4)).assertIsEnabled()
    }

    /** The speed button, by what it says: the words differ by language. */
    private fun ComposeUiTest.speed(description: String) =
        onNode(hasClickAction().and(hasAnyDescendant(hasContentDescription(description))), useUnmergedTree = true)

    private fun recordings(): RecordingsViewModel {
        val results = RecordingResults()
        return RecordingsViewModel(
            cameraId = door,
            at = null,
            observeCamera = ObserveCameraUseCase(FakeCameras(camera("door"))),
            observeFootage = ObserveFootageUseCase(footage),
            observeEvents = ObserveMotionEventsUseCase(FakeMotionEvents()),
            readFootage = ReadFootageUseCase(footage),
            exportFootage = ExportFootageUseCase(footage, FakeMedia(), results),
            deleteFootage = DeleteFootageUseCase(footage, FakeUnsavedRecordings()),
            results = results,
        )
    }

    private fun text(resource: StringResource, vararg args: Any): String = runBlocking { getString(resource, *args) }

    private fun jpeg(): ByteArray =
        ByteArrayOutputStream().also { ImageIO.write(BufferedImage(16, 16, BufferedImage.TYPE_INT_RGB), "jpeg", it) }.toByteArray()
}
