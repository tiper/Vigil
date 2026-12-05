package io.github.tiper.vigil.ui.notifications

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import platform.Foundation.NSURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationOpenSettingsURLString
import platform.UserNotifications.UNAuthorizationOptionAlert
import platform.UserNotifications.UNAuthorizationOptionSound
import platform.UserNotifications.UNAuthorizationStatusDenied
import platform.UserNotifications.UNUserNotificationCenter

@Composable
actual fun rememberNotificationAccess(): NotificationAccess {
    // Until asked, nothing has been refused.
    var allowed by remember { mutableStateOf(true) }
    val center = remember { UNUserNotificationCenter.currentNotificationCenter() }
    fun check() = center.getNotificationSettingsWithCompletionHandler { settings ->
        allowed = settings?.authorizationStatus != UNAuthorizationStatusDenied
    }
    // Coming back from the system's settings.
    LifecycleResumeEffect(Unit) {
        check()
        onPauseOrDispose {}
    }
    return remember {
        NotificationAccess(
            isAllowed = { allowed },
            // Shows the system prompt the first time; afterwards it returns the saved answer.
            request = { center.requestAuthorizationWithOptions(UNAuthorizationOptionAlert or UNAuthorizationOptionSound) { _, _ -> check() } },
            openSettings = {
                NSURL.URLWithString(UIApplicationOpenSettingsURLString)?.let {
                    UIApplication.sharedApplication.openURL(it, emptyMap<Any?, Any>(), null)
                }
            },
        )
    }
}

actual val canWatchInBackground: Boolean = false
