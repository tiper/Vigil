@file:OptIn(ExperimentalWasmJsInterop::class)

package io.github.tiper.vigil.ui.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import kotlin.js.ExperimentalWasmJsInterop
import kotlin.js.js

/** The browser drops the lock whenever the tab is hidden, so it's taken again on coming back. */
private fun holdScreen(): JsAny = js(
    """{
        const hold = { lock: null, active: true };
        hold.take = () => {
            if (hold.active && document.visibilityState === 'visible' && navigator.wakeLock) {
                navigator.wakeLock.request('screen').then(lock => { hold.lock = lock; }).catch(() => {});
            }
        };
        document.addEventListener('visibilitychange', hold.take);
        hold.take();
        return hold;
    }""",
)

private fun releaseScreen(hold: JsAny): Unit = js(
    """{
        hold.active = false;
        document.removeEventListener('visibilitychange', hold.take);
        if (hold.lock) hold.lock.release();
    }""",
)

private var holds = 0
private var hold: JsAny? = null

@Composable
actual fun KeepScreenOn() {
    DisposableEffect(Unit) {
        if (holds++ == 0) hold = holdScreen()
        onDispose {
            if (--holds == 0) {
                hold?.let(::releaseScreen)
                hold = null
            }
        }
    }
}
