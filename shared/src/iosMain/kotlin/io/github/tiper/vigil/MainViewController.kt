package io.github.tiper.vigil

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.uikit.OnFocusBehavior
import androidx.compose.ui.window.ComposeUIViewController
import io.github.tiper.vigil.di.createAppGraph
import io.github.tiper.vigil.notifications.CAMERA_ID_KEY
import io.github.tiper.vigil.notifications.startMotionNotifications
import io.github.tiper.vigil.ui.window.StatusBar
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSUserDomainMask
import platform.UIKit.UIViewController
import platform.UserNotifications.UNNotification
import platform.UserNotifications.UNNotificationPresentationOptionBanner
import platform.UserNotifications.UNNotificationPresentationOptionSound
import platform.UserNotifications.UNNotificationPresentationOptions
import platform.UserNotifications.UNNotificationResponse
import platform.UserNotifications.UNUserNotificationCenter
import platform.UserNotifications.UNUserNotificationCenterDelegateProtocol
import platform.darwin.NSObject

/** Cameras to open, from tapped motion notifications and widgets. */
internal val cameraRequests = Channel<String>(Channel.CONFLATED)

private class NotificationDelegate : NSObject(), UNUserNotificationCenterDelegateProtocol {
    override fun userNotificationCenter(
        center: UNUserNotificationCenter,
        didReceiveNotificationResponse: UNNotificationResponse,
        withCompletionHandler: () -> Unit,
    ) {
        (didReceiveNotificationResponse.notification.request.content.userInfo[CAMERA_ID_KEY] as? String)
            ?.let(cameraRequests::trySend)
        withCompletionHandler()
    }

    // Vigil shows its own banner while in front, so stay quiet then, unless its picture is down to a small window.
    override fun userNotificationCenter(
        center: UNUserNotificationCenter,
        willPresentNotification: UNNotification,
        withCompletionHandler: (UNNotificationPresentationOptions) -> Unit,
    ) = withCompletionHandler(if (graph.smallPicture.camera.value == null) 0u else UNNotificationPresentationOptionBanner or UNNotificationPresentationOptionSound)
}

/** The notification centre only holds its delegate weakly. */
private val notificationDelegate = NotificationDelegate()

internal val graph by lazy {
    val supportDirectory = NSSearchPathForDirectoriesInDomains(NSApplicationSupportDirectory, NSUserDomainMask, true)
        .first() as String
    createAppGraph("$supportDirectory/Vigil").also {
        UNUserNotificationCenter.currentNotificationCenter().delegate = notificationDelegate
        it.startMotionNotifications()
    }
}

@Suppress("FunctionName", "unused") // Called from Swift.
@OptIn(ExperimentalComposeUiApi::class)
fun MainViewController(): UIViewController = ComposeUIViewController(
    // Each screen makes room for the keyboard itself. Moving all of it up as well leaves a blank page on a phone held sideways.
    configure = { onFocusBehavior = OnFocusBehavior.DoNothing },
) {
    PrivacyCover(graph.appLock)
    App(graph, cameraRequests.receiveAsFlow())
}

/** Calls [listener] with whether the status bar should be hidden, now and whenever that changes. */
@Suppress("unused") // Called from Swift.
fun observeStatusBar(listener: (Boolean) -> Unit) = StatusBar.observe(listener)
