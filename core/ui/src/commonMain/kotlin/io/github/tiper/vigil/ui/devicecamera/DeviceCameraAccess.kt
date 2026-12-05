package io.github.tiper.vigil.ui.devicecamera

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable

/** What using this device as a camera needs the user to allow, and the ways to ask. */
@Stable
class DeviceCameraAccess(
    /** Asks to use the camera if that's still needed, then tells whether Vigil may. */
    val requestCamera: (onAnswer: (Boolean) -> Unit) -> Unit,
    /** The same for the microphone, for a stream with sound. */
    val requestMicrophone: (onAnswer: (Boolean) -> Unit) -> Unit,
    /** Opens the system's settings, the only place a refusal can be undone. */
    val openSettings: () -> Unit,
)

/** `null` where the device can't be a camera: no camera, or a platform that stops apps in the background. */
@Composable
expect fun rememberDeviceCameraAccess(): DeviceCameraAccess?
