package io.github.tiper.vigil.crash

import io.github.tiper.vigil.data.PlatformContext
import kotlinx.browser.window
import org.w3c.dom.ErrorEvent

internal actual fun catchCrashes(context: PlatformContext, keep: (trace: String, version: String?, platform: String) -> Unit) {
    val platform = "Web, ${window.navigator.userAgent}"
    window.addEventListener("error", { event ->
        if (event is ErrorEvent) {
            runCatching { keep("${event.message}\n    at ${event.filename}:${event.lineno}:${event.colno}", null, platform) }
        }
    })
}
