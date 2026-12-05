package io.github.tiper.vigil.ui.lock

import androidx.compose.runtime.Composable

/**
 * Asks the device to confirm its owner, by fingerprint, face or the device's own screen lock,
 * showing [reason]; the returned function takes what to do with the answer. `null` where the
 * device can't (no screen lock set, desktop, browsers).
 */
@Composable
expect fun rememberDeviceUnlock(reason: String): ((onResult: (Boolean) -> Unit) -> Unit)?
