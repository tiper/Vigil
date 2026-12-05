package io.github.tiper.vigil.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.navigationevent.DirectNavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import kotlinx.browser.window
import org.w3c.dom.events.Event
import org.w3c.dom.events.KeyboardEvent

/** keyCode of the Back button on LG webOS remotes. */
private const val WEBOS_BACK = 461

@Composable
internal actual fun PlatformBackKeys(isAtRoot: Boolean) {
    val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher ?: return
    val input = remember { DirectNavigationEventInput() }
    val atRoot by rememberUpdatedState(isAtRoot)
    DisposableEffect(dispatcher) {
        dispatcher.addInput(input)
        val listener: (Event) -> Unit = { event ->
            if ((event as KeyboardEvent).keyCode == WEBOS_BACK) {
                event.preventDefault()
                if (atRoot) webOSPlatformBack() else input.backCompleted()
            }
        }
        window.addEventListener("keydown", listener)
        onDispose {
            window.removeEventListener("keydown", listener)
            dispatcher.removeInput(input)
        }
    }
}

/** Returns to the webOS launcher, as LG asks apps to do on Back from their first screen. */
private fun webOSPlatformBack(): Unit = js("{ if (window.webOSSystem) window.webOSSystem.platformBack(); }")
