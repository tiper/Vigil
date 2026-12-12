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
    /** Vigil opening itself, so the camera comes back after a restart; `null` where that's never needed. */
    val reopening: Reopening? = null,
)

/**
 * Vigil opening itself from the background, which lets the camera come back by itself after the
 * platform restarts Vigil.
 */
@Stable
class Reopening(
    /** Whether the system allows it now. */
    val allowed: () -> Boolean,
    /** Opens the system's switch that allows it. */
    val allow: () -> Unit,
)

/** `null` where the device can't be a camera: no camera, or a platform that stops apps in the background. */
@Composable
expect fun rememberDeviceCameraAccess(): DeviceCameraAccess?
