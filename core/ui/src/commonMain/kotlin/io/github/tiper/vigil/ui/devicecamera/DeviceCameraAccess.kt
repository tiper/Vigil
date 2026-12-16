package io.github.tiper.vigil.ui.devicecamera

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import kotlinx.coroutines.flow.Flow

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
    /** Vigil running on with the screen off, which phones may stop to save the battery; `null` off Android. */
    val keepRunning: KeepRunning? = null,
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

/** Vigil running on in the background with the screen off, which phones may pause to save the battery. */
@Stable
class KeepRunning(
    /** Whether the device is on a charger, as that changes. */
    val onCharger: Flow<Boolean>,
    /** Whether the system's battery saving leaves Vigil running now. */
    val allowed: () -> Boolean,
    /** Asks the system to leave Vigil running. */
    val allow: () -> Unit,
    /** `null` where the phone has none of the makers' screens Vigil knows and may open. */
    val makerList: MakerList? = null,
)

/**
 * The phone maker's own list of apps that may run in the background. What it says can't be read, so
 * the user says when it's done.
 */
@Stable
class MakerList(
    /** Opens it, else Vigil's own page if that won't open. */
    val open: () -> Unit,
    /** Whether it's Huawei's App launch, whose switches can be named. */
    val isAppLaunch: Boolean,
)

/** `null` where the device can't be a camera: no camera, or a platform that stops apps in the background. */
@Composable
expect fun rememberDeviceCameraAccess(): DeviceCameraAccess?
