package io.github.tiper.vigil.notifications

import io.github.tiper.vigil.di.AppGraph
import io.github.tiper.vigil.domain.model.MotionEvent
import io.github.tiper.vigil.feature.motion.title
import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.create
import platform.Foundation.writeToURL
import platform.UIKit.UIApplication
import platform.UIKit.UIApplicationState
import platform.UserNotifications.UNMutableNotificationContent
import platform.UserNotifications.UNNotificationAttachment
import platform.UserNotifications.UNNotificationRequest
import platform.UserNotifications.UNNotificationSound
import platform.UserNotifications.UNUserNotificationCenter

/** The `userInfo` key holding the camera a motion notification is about. */
const val CAMERA_ID_KEY = "cameraId"

/** Starts motion detection, notifying while Vigil is in the background (for as long as iOS lets it run). */
fun AppGraph.startMotionNotifications() {
    // Motion is all Vigil notifies of; one just added may not be delivered yet.
    val removePictures = {
        UNUserNotificationCenter.currentNotificationCenter().run {
            removeAllPendingNotificationRequests()
            removeAllDeliveredNotifications()
        }
    }
    forEachMotionEvent(removePictures = removePictures) { event ->
        val active = withContext(Dispatchers.Main) {
            UIApplication.sharedApplication.applicationState == UIApplicationState.UIApplicationStateActive
        }
        // In the background a small window may be hidden by a locked screen, which tells Vigil nothing: one alert
        // too many beats a missed one.
        if (!smallPicture.worthNotifying(event, inFront = active, onScreen = active)) return@forEachMotionEvent
        val content = UNMutableNotificationContent().apply {
            setTitle(event.title())
            setSound(UNNotificationSound.defaultSound)
            setThreadIdentifier(event.cameraId.value)
            setUserInfo(mapOf(CAMERA_ID_KEY to event.cameraId.value))
            event.pictureAttachment()?.let { setAttachments(listOf(it)) }
        }
        UNUserNotificationCenter.currentNotificationCenter().addNotificationRequest(
            UNNotificationRequest.requestWithIdentifier(event.id, content, trigger = null),
            withCompletionHandler = null,
        )
    }
}

/** iOS attaches pictures by file, and moves the file into its own store. */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
private fun MotionEvent.pictureAttachment(): UNNotificationAttachment? {
    val jpeg = jpeg ?: return null
    val url = NSURL.fileURLWithPath(NSTemporaryDirectory() + "motion-$id.jpg")
    val data = jpeg.usePinned { NSData.create(bytes = it.addressOf(0), length = jpeg.size.toULong()) }
    if (!data.writeToURL(url, atomically = true)) return null
    return UNNotificationAttachment.attachmentWithIdentifier(id, url, options = null, error = null)
}
