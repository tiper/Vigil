package io.github.tiper.vigil.feature.viewer

import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.PtzPreset
import io.github.tiper.vigil.domain.model.WebPtz
import io.github.tiper.vigil.domain.model.WebPtzBrand
import io.github.tiper.vigil.domain.repository.OnvifRepository
import io.github.tiper.vigil.domain.repository.WebPtzRepository
import io.github.tiper.vigil.domain.usecase.PtzUseCase
import io.github.tiper.vigil.feature.viewer.resources.Res
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_delete
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_delete_confirm
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_delete_title
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_save
import io.github.tiper.vigil.feature.viewer.resources.ptz_preset_save_confirm
import io.github.tiper.vigil.feature.viewer.resources.ptz_presets
import io.github.tiper.vigil.feature.viewer.resources.ptz_set_home
import io.github.tiper.vigil.testing.FakeOnvif
import io.github.tiper.vigil.testing.FakeWebPtz
import io.github.tiper.vigil.testing.camera
import io.github.tiper.vigil.ui.chrome.ChromeState
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString

/** The saved positions of a camera that's changed on a synced device while they're open. */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
class PresetsMenuTest {
    private val onvif = Positions()
    private val before = camera("a").copy(onvif = at("192.0.2.5"), credentials = Credentials("viewer", "old"))
    private val shown = MutableStateFlow(before)

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private fun at(host: String) = OnvifBinding("http://$host/onvif/device_service", "main", supportsPtz = true)

    /** In the language of the computer the test runs on, as the menu is. */
    private fun string(resource: StringResource, vararg args: Any) = runBlocking { getString(resource, *args) }

    /** The menu, opened. */
    private fun menu(then: ComposeUiTest.() -> Unit) = runComposeUiTest {
        val scope = CoroutineScope(Dispatchers.Main)
        val ptz = ViewerPtz(scope, PtzUseCase(onvif, WebPositions()), shown, flowOf(true)) { shown.value }
        val chrome = ChromeState()
        setContent {
            val camera by shown.collectAsState()
            val questions = rememberPresetQuestions(camera)
            PresetsMenu(ptz, ptz.canSavePresets(camera), chrome, questions)
            PresetDialogs(ptz, questions, chrome)
        }
        onNodeWithContentDescription(string(Res.string.ptz_presets)).performClick()
        then()
        scope.cancel()
    }

    private fun ComposeUiTest.askToDelete() {
        onNodeWithContentDescription(string(Res.string.ptz_preset_delete, "Door")).performClick()
        onNodeWithText(string(Res.string.ptz_preset_delete_title, "Door")).assertIsDisplayed()
    }

    private fun ComposeUiTest.typeAName() {
        onNodeWithText(string(Res.string.ptz_preset_save)).performClick()
        onNode(hasSetTextAction()).performTextInput("Gate")
    }

    @Test
    fun aPositionIsDeletedOnTheCameraItWasAskedAbout() = menu {
        askToDelete()
        onNodeWithText(string(Res.string.ptz_preset_delete_confirm)).performClick()
        waitForIdle()
        assertEquals(listOf("192.0.2.5 deletes 1"), onvif.told)
    }

    @Test
    fun theQuestionGoesWhenTheCameraMovesToAnotherAddress() = menu {
        askToDelete()
        shown.value = before.copy(onvif = at("192.0.2.9"))
        onNodeWithText(string(Res.string.ptz_preset_delete_title, "Door")).assertDoesNotExist()
    }

    @Test
    fun theQuestionGoesWhenTheCameraGetsAnotherSignIn() = menu {
        askToDelete()
        shown.value = before.copy(credentials = Credentials("viewer", "new"))
        onNodeWithText(string(Res.string.ptz_preset_delete_title, "Door")).assertDoesNotExist()
    }

    @Test
    fun theNameGoesWhenTheCameraMovesToAnotherAddress() = menu {
        typeAName()
        shown.value = before.copy(onvif = at("192.0.2.9"))
        onNode(hasSetTextAction()).assertDoesNotExist()
    }

    /** What's in it acts at once on the camera shown: setting home, or going to a position. */
    @Test
    fun theMenuClosesWhenTheCameraMovesToAnotherAddress() = menu {
        onNodeWithText(string(Res.string.ptz_set_home)).assertIsDisplayed()
        shown.value = before.copy(onvif = at("192.0.2.9"))
        onNodeWithText(string(Res.string.ptz_set_home)).assertDoesNotExist()
    }

    /** There's nothing to save or delete there, but its positions can be gone to. */
    @Test
    fun theMenuClosesWhenTheCamerasWebControlsChange() {
        shown.value = before.copy(onvif = null, webPtz = WebPtz(WebPtzBrand.Hikvision, "http://192.0.2.5"))
        menu {
            onNodeWithText("Door").assertIsDisplayed()
            shown.value = before.copy(onvif = null, webPtz = WebPtz(WebPtzBrand.Hikvision, "http://192.0.2.9"))
            onNodeWithText("Door").assertDoesNotExist()
        }
    }

    @Test
    fun aHalfTypedNameStaysWhenTheCameraIsOnlyRenamed() = menu {
        typeAName()
        shown.value = before.copy(name = "Porch")
        onNodeWithText(string(Res.string.ptz_preset_save_confirm)).performClick()
        waitForIdle()
        assertEquals(listOf("192.0.2.5 saves Gate"), onvif.told)
    }

    /** Cameras that each keep a position under the same token, as real ones do. */
    private class Positions : OnvifRepository by FakeOnvif() {
        val told = mutableListOf<String>()

        private val OnvifBinding.host get() = deviceServiceUrl.substringAfter("//").substringBefore("/")

        override suspend fun presets(binding: OnvifBinding, credentials: Credentials?) = listOf(DOOR)

        override suspend fun savePreset(binding: OnvifBinding, credentials: Credentials?, name: String) {
            told += "${binding.host} saves $name"
        }

        override suspend fun deletePreset(binding: OnvifBinding, credentials: Credentials?, preset: PtzPreset) {
            told += "${binding.host} deletes ${preset.token}"
        }
    }

    /** The same, for cameras turned through their web pages. */
    private class WebPositions : WebPtzRepository by FakeWebPtz() {
        override suspend fun presets(ptz: WebPtz, credentials: Credentials?) = listOf(DOOR)
    }

    private companion object {
        val DOOR = PtzPreset("1", "Door")
    }
}
