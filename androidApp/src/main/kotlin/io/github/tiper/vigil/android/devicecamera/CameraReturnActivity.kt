package io.github.tiper.vigil.android.devicecamera

import android.app.Activity
import android.os.Bundle

/**
 * Vigil on screen for a moment, showing nothing, over whatever is there and over the lock screen.
 * Since Android 11, a camera service that Android restarted in the background may not use the
 * camera until the app has been on screen; starting the service from here counts as that.
 */
class CameraReturnActivity : Activity() {
    override fun onResume() {
        super.onResume()
        // Started here, not through DeviceCameraService.tryAgain(), which would only get to it
        // once this has finished and left the screen. The service still checks what it may do.
        catching("start the camera again") { DeviceCameraService.start(this) }
        finish()
        @Suppress("DEPRECATION") // Its replacement needs Android 14.
        overridePendingTransition(0, 0)
    }
}
