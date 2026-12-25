package io.github.tiper.vigil.feature.settings

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.waitUntilExactlyOneExists
import io.github.tiper.vigil.core.ui.resources.Res as CoreRes
import io.github.tiper.vigil.core.ui.resources.delete
import io.github.tiper.vigil.domain.model.CameraId
import io.github.tiper.vigil.domain.model.FootageSegment
import io.github.tiper.vigil.feature.settings.resources.Res
import io.github.tiper.vigil.feature.settings.resources.footage_delete_all
import io.github.tiper.vigil.feature.settings.resources.footage_deleted
import io.github.tiper.vigil.feature.settings.resources.footage_not_deleted
import io.github.tiper.vigil.testing.FakeCameras
import io.github.tiper.vigil.testing.FakeFootage
import io.github.tiper.vigil.testing.FakeSettings
import io.github.tiper.vigil.testing.FakeUnsavedRecordings
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.ExperimentalTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class, ExperimentalTime::class)
class DeleteRecordingsTest {
    private val footage = FakeFootage().apply {
        segments.value = listOf(FootageSegment(CameraId("a"), Clock.System.now(), 2.minutes, bytes = 1))
    }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    /** Deletes all recordings in Settings, and waits to be told [message]. */
    private fun deleteAll(message: StringResource) = runComposeUiTest {
        val viewModel = settingsViewModel(FakeCameras(), FakeSettings(), footage, FakeUnsavedRecordings())
        setContent { SettingsScreen(onOpenSync = {}, onOpenAppLock = {}, onOpenDeviceCamera = {}, onBack = null, viewModel = viewModel) }
        val row = hasText(getString(Res.string.footage_delete_all)) and isEnabled()
        waitUntilExactlyOneExists(row)
        onNode(row).performScrollTo().performClick()
        onNodeWithText(getString(CoreRes.string.delete)).performClick()
        waitUntilExactlyOneExists(hasText(getString(message)))
    }

    @Test
    fun saysTheyAreDeleted() = deleteAll(Res.string.footage_deleted)

    @Test
    fun saysWhenSomeCouldNotBe() {
        footage.failing = true
        deleteAll(Res.string.footage_not_deleted)
    }
}
