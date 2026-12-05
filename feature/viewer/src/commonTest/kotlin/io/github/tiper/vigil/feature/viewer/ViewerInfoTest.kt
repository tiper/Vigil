package io.github.tiper.vigil.feature.viewer

import io.github.tiper.vigil.domain.model.Camera
import io.github.tiper.vigil.domain.model.CameraInfo
import io.github.tiper.vigil.domain.model.Credentials
import io.github.tiper.vigil.domain.model.OnvifBinding
import io.github.tiper.vigil.domain.repository.OnvifRepository
import io.github.tiper.vigil.domain.usecase.CameraInfoUseCase
import io.github.tiper.vigil.domain.usecase.RestartCameraUseCase
import io.github.tiper.vigil.testing.FakeOnvif
import io.github.tiper.vigil.testing.camera
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class ViewerInfoTest {
    private val onvif = FakeOnvif().apply { info = cameraInfo(clockOffset = 5.minutes) }
    private val messages = Channel<ViewerMessage>(Channel.UNLIMITED)
    private val door = camera("door").copy(onvif = OnvifBinding("http://door/onvif", "main", supportsPtz = false))

    private fun cameraInfo(clockOffset: Duration?) =
        CameraInfo("Acme", "Dome", "1.0", "123", "hw", "door", clockOffset)

    private fun TestScope.info(onScreen: Camera? = door) = ViewerInfo(
        scope = eager,
        useCase = CameraInfoUseCase(onvif),
        restartCamera = RestartCameraUseCase(onvif),
        messages = messages,
        shown = { onScreen },
    )

    @Test
    fun showingAsksTheCameraAndHidingForgetsIt() = runTest {
        val info = info()
        info.show()
        assertEquals(CameraInfoState.Shown(onvif.info!!), info.state.value)
        assertTrue((info.state.value as CameraInfoState.Shown).clockWrong)

        info.hide()
        assertNull(info.state.value)
    }

    @Test
    fun aCameraThatDoesntAnswerSaysSo() = runTest {
        onvif.info = null
        val info = info()
        info.show()
        assertEquals(CameraInfoState.Failed, info.state.value)
    }

    @Test
    fun settingTheClockShowsItRight() = runTest {
        val info = info()
        info.show()
        info.setClock()

        val shown = info.state.value as CameraInfoState.Shown
        assertEquals(1, onvif.clockSets)
        assertFalse(shown.clockWrong)
        assertFalse(shown.clockFailed)
        assertFalse(shown.settingClock)
    }

    @Test
    fun aClockThatSaysYesAndStaysWrongCountsAsFailed() = runTest {
        // As Dafang Hacks cameras do.
        onvif.clockStaysWrong = true
        val info = info()
        info.show()
        info.setClock()

        val shown = info.state.value as CameraInfoState.Shown
        assertTrue(shown.clockWrong)
        assertTrue(shown.clockFailed)
    }

    @Test
    fun aClockThatCantBeSetSaysSo() = runTest {
        val info = info()
        info.show()
        onvif.failing = true
        info.setClock()

        assertTrue((info.state.value as CameraInfoState.Shown).clockFailed)
    }

    @Test
    fun hidingWhileItLoadsKeepsItHidden() = runTest {
        val answer = CompletableDeferred<Unit>()
        val slow = object : OnvifRepository by onvif {
            override suspend fun info(binding: OnvifBinding, credentials: Credentials?): CameraInfo {
                answer.await()
                return onvif.info(binding, credentials)
            }
        }
        val info = ViewerInfo(eager, CameraInfoUseCase(slow), RestartCameraUseCase(slow), messages) { door }
        info.show()
        assertEquals(CameraInfoState.Loading, info.state.value)
        info.hide()
        answer.complete(Unit)
        assertNull(info.state.value)
    }

    @Test
    fun restartingSaysHowItWent() = runTest {
        val info = info()
        info.restart()
        assertEquals(ViewerMessage.Restarting, messages.tryReceive().getOrNull())
        assertEquals(1, onvif.restarts)

        onvif.failing = true
        info.restart()
        assertEquals(ViewerMessage.RestartFailed, messages.tryReceive().getOrNull())
    }

    @Test
    fun onlyOnvifCamerasHaveInfoOrRestart() = runTest {
        val info = info()
        assertTrue(info.canShow(door))
        assertTrue(info.canRestart(door))
        assertFalse(info.canShow(camera("plain")))
        assertFalse(info.canRestart(camera("plain")))
    }
}

/** Runs what's launched in it straight away, until the test ends. */
@OptIn(ExperimentalCoroutinesApi::class)
private val TestScope.eager: CoroutineScope get() = CoroutineScope(backgroundScope.coroutineContext + UnconfinedTestDispatcher(testScheduler))
