package io.github.tiper.vigil.feature.viewer

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.model.PtzVelocity
import io.github.tiper.vigil.domain.usecase.PtzUseCase
import io.github.tiper.vigil.feature.viewer.resources.Res
import io.github.tiper.vigil.feature.viewer.resources.ptz_pan_left
import io.github.tiper.vigil.testing.FakeOnvif
import io.github.tiper.vigil.testing.FakeWebPtz
import io.github.tiper.vigil.testing.camera
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.jetbrains.compose.resources.getString

/**
 * A key held to turn the camera when the window goes to the back, as with Cmd-Tab: its release
 * goes to the other app, and on desktop the focus inside the window doesn't move.
 */
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
class PtzWindowFocusTest {
    private val window = object : WindowInfo {
        override var isWindowFocused by mutableStateOf(true)
    }

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    @Composable
    private fun InWindow(content: @Composable () -> Unit) = CompositionLocalProvider(LocalWindowInfo provides window, content = content)

    @Test
    fun anArrowKeyHeldStopsTheCameraWhenTheWindowGoesToTheBack() = runComposeUiTest {
        val sent = mutableListOf<PtzVelocity?>()
        setContent {
            InWindow {
                Box(Modifier.size(100.dp).testTag("picture").ptzKeys(zooms = false, { sent += it }, { sent += null }).focusable())
            }
        }
        onNodeWithTag("picture").requestFocus().performKeyInput { keyDown(Key.DirectionLeft) }
        window.isWindowFocused = false
        waitForIdle()
        assertEquals(listOf(PtzVelocity(pan = -PTZ_SPEED), null), sent)
    }

    @Test
    fun aButtonHeldByAKeyStopsTheCameraWhenTheWindowGoesToTheBack() = runComposeUiTest {
        val onvif = FakeOnvif()
        val shown = camera("a").copy(onvif = OnvifBinding("http://192.0.2.5/onvif/device_service", "main", supportsPtz = true))
        val scope = CoroutineScope(Dispatchers.Main)
        val ptz = ViewerPtz(scope, PtzUseCase(onvif, FakeWebPtz()), flowOf(shown), flowOf(true)) { shown }
        setContent { InWindow { PtzPad(ptz) } }
        val left = runBlocking { getString(Res.string.ptz_pan_left) }
        onNodeWithContentDescription(left).requestFocus().performKeyInput { keyDown(Key.Enter) }
        window.isWindowFocused = false
        waitForIdle()
        assertEquals(listOf(PtzVelocity(pan = -PTZ_SPEED), null), onvif.turns.map { it.velocity })
        scope.cancel()
    }
}
