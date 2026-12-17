package io.github.tiper.vigil.ui.notifications

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import io.github.tiper.vigil.ui.theme.isApplePhone

/** Whether Vigil may show notifications, and the ways to change that. */
@Stable
class NotificationAccess(
    /** Read while composing: follows the answer, including a change in the system's settings. */
    private val isAllowed: () -> Boolean,
    /**
     * Asks for permission, where the platform needs it (Android 13+, iOS). Call it in response to
     * the user turning on something that notifies.
     */
    val request: () -> Unit,
    /** Opens the system's settings, the only place a refusal can be undone. */
    val openSettings: () -> Unit,
) {
    val allowed: Boolean get() = isAllowed()
}

@Composable
expect fun rememberNotificationAccess(): NotificationAccess

/** Whether Vigil can keep watching with the app closed. */
expect val canWatchInBackground: Boolean

/** Whether the system stops Vigil once it's left, and the alerts with it: an iPhone does. */
val alertsStopWhenLeft: Boolean get() = isApplePhone
