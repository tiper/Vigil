package io.github.tiper.vigil.feature.viewer

import androidx.compose.animation.core.tween
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.ui.NavDisplay
import io.github.tiper.vigil.domain.usecase.CameraSpeakerUseCase
import io.github.tiper.vigil.testing.FakeSpeaker
import io.github.tiper.vigil.testing.camera
import io.github.tiper.vigil.ui.chrome.ChromeState
import io.github.tiper.vigil.ui.feed.Microphone
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
class TalkButtonTest {
    private val speaker = FakeSpeaker()
    private var recording = false
    private val app = Window()
    private val backStack = mutableStateListOf(LIST, VIEWER)
    private var buttonShown by mutableStateOf(true)
    private var small by mutableStateOf(false)

    @BeforeTest
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @AfterTest
    fun tearDown() = Dispatchers.resetMain()

    private val microphone = object : Microphone {
        override val isAllowed = true
        override fun request(onRefused: () -> Unit) = Unit
        override fun openSettings() = Unit
        override fun start() = true.also { recording = true }
        override fun stop() = ByteArray(8_000).also { recording = false }
    }

    /** Talk held down on a camera's screen, opened from a list as the app opens it, then [then]. */
    private fun holding(then: ComposeUiTest.() -> Unit) = talking({ performTouchInput { down(center) } }, then)

    private fun talking(start: SemanticsNodeInteraction.() -> Unit, then: ComposeUiTest.() -> Unit) = runComposeUiTest {
        val camera = camera("a")
        val talk = ViewerTalk(CoroutineScope(Dispatchers.Main), CameraSpeakerUseCase(speaker), flowOf(camera), Channel(Channel.BUFFERED)) { camera }
        val chrome = ChromeState()
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides app) {
                NavDisplay(
                    backStack = backStack,
                    onBack = { backStack.removeLast() },
                    transitionSpec = { slideInHorizontally(tween(SLIDE)) { it } togetherWith slideOutHorizontally(tween(SLIDE)) { -it / 4 } },
                    popTransitionSpec = { slideInHorizontally(tween(SLIDE)) { -it / 4 } togetherWith slideOutHorizontally(tween(SLIDE)) { it } },
                    entryProvider = entryProvider {
                        entry(LIST) { Box(Modifier.fillMaxSize()) }
                        entry(VIEWER) {
                            Box(Modifier.fillMaxSize()) {
                                val talking = rememberTalking(talk, chrome, microphone)
                                SideEffect { talking?.small = small }
                                if (buttonShown && !small) TalkButton(talk, talking, named = false)
                            }
                        }
                        entry(EDITOR) { Box(Modifier.fillMaxSize()) }
                    },
                )
            }
        }
        waitForIdle()
        onNode(hasClickAction()).start()
        waitForIdle()
        assertTrue(recording)
        then()
        waitForIdle()
        assertFalse(recording)
    }

    @Test
    fun lettingGoSendsWhatWasSaid() {
        holding { onNode(hasClickAction()).performTouchInput { up() } }
        assertEquals(1, speaker.played.size)
    }

    /** As when the phone turns: the screen stays. */
    @Test
    fun theButtonGoingFromUnderTheFingerSendsWhatWasSaid() {
        holding { buttonShown = false }
        assertEquals(1, speaker.played.size)
    }

    /** The button goes before the screen has said that the picture is small. */
    @Test
    fun goingToTheSmallWindowSendsNothing() {
        holding { small = true }
        assertEquals(0, speaker.played.size)
    }

    /** Compose ends the touch as the button goes, just as if the finger had lifted. */
    @Test
    fun goingBackSendsNothing() {
        holding { backStack.removeLast() }
        assertEquals(0, speaker.played.size)
    }

    @Test
    fun lettingGoAsTheScreenSlidesAwaySendsNothing() {
        holding {
            mainClock.autoAdvance = false
            backStack.removeLast()
            mainClock.advanceTimeBy(100)
            onNode(hasClickAction()).performTouchInput { up() }
            mainClock.autoAdvance = true
        }
        assertEquals(0, speaker.played.size)
    }

    @Test
    fun openingAnotherScreenOnTopSendsNothing() {
        holding { backStack += EDITOR }
        assertEquals(0, speaker.played.size)
    }

    @Test
    fun theAppGoingToTheBackgroundSendsNothing() {
        holding { runOnUiThread { app.lifecycle.currentState = Lifecycle.State.CREATED } }
        assertEquals(0, speaker.played.size)
    }

    /** Going home on Android: the app is paused, its touch taken away, and only then is it stopped. */
    @OptIn(InternalComposeUiApi::class)
    @Test
    fun aTouchTakenAwayAsTheAppGoesSendsNothing() {
        holding {
            runOnUiThread { app.lifecycle.currentState = Lifecycle.State.STARTED }
            waitForIdle()
            runOnUiThread { (this as SkikoComposeUiTest).scene.cancelPointerInput() }
        }
        assertEquals(0, speaker.played.size)
    }

    /** As when another window has taken the focus. */
    @Test
    fun lettingGoInAWindowWithoutFocusSendsWhatWasSaid() {
        holding {
            runOnUiThread { app.lifecycle.currentState = Lifecycle.State.STARTED }
            waitForIdle()
            onNode(hasClickAction()).performTouchInput { up() }
        }
        assertEquals(1, speaker.played.size)
    }

    /** With a key or a screen reader, there's no finger whose touch would end. */
    @Test
    fun theAppGoingToTheBackgroundStopsWhatAPressStarted() {
        talking({ performSemanticsAction(SemanticsActions.OnClick) }) {
            runOnUiThread { app.lifecycle.currentState = Lifecycle.State.CREATED }
        }
        assertEquals(0, speaker.played.size)
    }

    /** The app's window, which the test moves to the background. */
    private class Window : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    private companion object {
        const val LIST = "list"
        const val VIEWER = "viewer"
        const val EDITOR = "editor"
        const val SLIDE = 300
    }
}
