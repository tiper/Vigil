package io.github.tiper.vigil.ui.window

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import java.io.IOException

private var holds = 0
private var assertion: Process? = null

@Composable
actual fun KeepScreenOn() {
    DisposableEffect(Unit) {
        if (holds++ == 0) assertion = holdDisplay()
        onDispose {
            if (--holds == 0) {
                assertion?.destroy()
                assertion = null
            }
        }
    }
}

/** macOS's own tool, tied to Vigil's process so it can't outlive a crash. Elsewhere, the display settings decide. */
private fun holdDisplay(): Process? {
    if (!System.getProperty("os.name").orEmpty().startsWith("Mac")) return null
    return try {
        ProcessBuilder("caffeinate", "-d", "-w", ProcessHandle.current().pid().toString()).start()
    } catch (_: IOException) {
        null
    }
}
