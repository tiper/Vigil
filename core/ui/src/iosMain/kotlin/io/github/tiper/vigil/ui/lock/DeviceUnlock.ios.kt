package io.github.tiper.vigil.ui.lock

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import kotlinx.cinterop.ExperimentalForeignApi
import platform.LocalAuthentication.LAContext
import platform.LocalAuthentication.LAPolicyDeviceOwnerAuthentication
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

@OptIn(ExperimentalForeignApi::class)
@Composable
actual fun rememberDeviceUnlock(reason: String): ((onResult: (Boolean) -> Unit) -> Unit)? {
    // Face ID or Touch ID, falling back to the device passcode.
    val available = remember { LAContext().canEvaluatePolicy(LAPolicyDeviceOwnerAuthentication, error = null) }
    if (!available) return null
    return remember(reason) {
        { onResult ->
            LAContext().evaluatePolicy(LAPolicyDeviceOwnerAuthentication, localizedReason = reason) { success, _ ->
                dispatch_async(dispatch_get_main_queue()) { onResult(success) }
            }
        }
    }
}
