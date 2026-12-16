package io.github.tiper.vigil

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.tiper.vigil.domain.lock.AppLock
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationDidBecomeActiveNotification
import platform.UIKit.UIApplicationWillResignActiveNotification
import platform.UIKit.UIColor
import platform.UIKit.UIImage
import platform.UIKit.UIImageView
import platform.UIKit.UIViewContentMode
import platform.UIKit.UIViewController
import platform.UIKit.UIWindow
import platform.UIKit.UIWindowLevelAlert
import platform.UIKit.UIWindowScene
import platform.UIKit.labelColor
import platform.UIKit.systemBackgroundColor

/**
 * Keeps the cameras out of the app switcher while the app lock is on: iOS takes its picture of an app
 * as it leaves the screen, well before the lock itself comes down.
 */
@Composable
internal fun PrivacyCover(appLock: AppLock) {
    val enabled by appLock.isEnabled.collectAsStateWithLifecycle(false)
    if (!enabled) return
    DisposableEffect(Unit) {
        var cover: UIWindow? = null
        val center = NSNotificationCenter.defaultCenter
        val leaving = center.addObserverForName(UIApplicationWillResignActiveNotification, null, NSOperationQueue.mainQueue) {
            if (cover == null) cover = coverWindow()
        }
        val back = center.addObserverForName(UIApplicationDidBecomeActiveNotification, null, NSOperationQueue.mainQueue) {
            cover?.hidden = true
            cover = null
        }
        onDispose {
            center.removeObserver(leaving)
            center.removeObserver(back)
            cover?.hidden = true
        }
    }
}

/** Above everything, a dialog or a playing video included. */
@OptIn(ExperimentalForeignApi::class)
private fun coverWindow(): UIWindow? {
    val scene = UIApplication.sharedApplication.connectedScenes.firstNotNullOfOrNull { it as? UIWindowScene } ?: return null
    val lock = UIImageView(UIImage.systemImageNamed("lock.fill")).apply {
        tintColor = UIColor.labelColor
        contentMode = UIViewContentMode.UIViewContentModeCenter
    }
    return UIWindow(windowScene = scene).apply {
        windowLevel = UIWindowLevelAlert + 1
        rootViewController = UIViewController().apply {
            lock.backgroundColor = UIColor.systemBackgroundColor
            view = lock
        }
        hidden = false
    }
}
