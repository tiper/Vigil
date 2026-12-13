package io.github.tiper.vigil.android.devicecamera

import android.app.Activity
import android.os.Bundle
import io.github.tiper.vigil.ui.devicecamera.askToKeepRunning

/**
 * What the camera notification's "Keep running" opens: Vigil, showing nothing, asks Android to let it
 * run in the background, and once the user is back has the notification say what's true then.
 * Android's own screens tell Vigil nothing, so the notification would ask on after a yes.
 */
class KeepRunningActivity : Activity() {
    private var asked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        asked = savedInstanceState?.getBoolean(ASKED) ?: false
    }

    override fun onResume() {
        super.onResume()
        // Showing nothing, it mustn't stay when nothing opened over it.
        if (!asked) {
            asked = true
            if (askToKeepRunning()) return
        }
        // Started while still on screen, which Android allows from here. The service is running, as
        // only its notification has the button, and makes the notification afresh as it starts.
        catching("update the camera's notification") { DeviceCameraService.start(this) }
        finish()
        @Suppress("DEPRECATION") // Its replacement needs Android 14.
        overridePendingTransition(0, 0)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(ASKED, asked)
    }

    private companion object {
        const val ASKED = "asked"
    }
}
