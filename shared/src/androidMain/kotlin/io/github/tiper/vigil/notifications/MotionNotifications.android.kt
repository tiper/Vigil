package io.github.tiper.vigil.notifications

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Matrix
import android.os.Build
import android.os.Bundle
import io.github.tiper.vigil.di.AppGraph
import io.github.tiper.vigil.domain.model.PictureOrientation
import io.github.tiper.vigil.feature.motion.title
import io.github.tiper.vigil.shared.resources.Res
import io.github.tiper.vigil.shared.resources.notification_channel
import io.github.tiper.vigil.shared.resources.notification_channel_description
import io.github.tiper.vigil.ui.feed.decodeSmall
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import org.jetbrains.compose.resources.getString

/** The [Intent] extra holding the camera a motion notification is about. */
const val EXTRA_CAMERA_ID = "io.github.tiper.vigil.CAMERA_ID"

private const val CHANNEL_ID = "motion"

/** The id of every motion notification; its tag says which camera it's about. */
private const val MOTION_ID = 0

/** The longer side a notification's picture is decoded for, in pixels: about a phone's width. */
private const val PICTURE_SIDE = 1080

/**
 * Starts motion detection, notifying while no Vigil screen is visible, or of other cameras than the one in
 * a small window. Tapping a notification
 * opens [activity] with [EXTRA_CAMERA_ID]; [icon] marks them in the status bar. Call once, from
 * `Application.onCreate`, so that no screen opens unseen.
 *
 * Cameras are only watched with Vigil on screen or with "Watch with Vigil closed" on: Android starts
 * this process for many reasons, and each stream costs battery and data for an alert it may freeze.
 */
fun AppGraph.startMotionNotifications(context: Application, activity: Class<*>, icon: Int) {
    val manager = context.getSystemService(NotificationManager::class.java)
    val screens = context.screensInSight()
    val allowed = combine(screens, observeViewSettings().map { it.watchInBackground }) { inSight, watch -> inSight > 0 || watch }
    // The cameras notified of by this process: Android may not list one just posted yet.
    val posted = mutableSetOf<String>()
    forEachMotionEvent(allowed = allowed.lingering(), removePictures = { manager.cancelMotionNotifications(posted) }) { event ->
        if (!smallPicture.worthNotifying(event, inFront = isInForeground(), onScreen = screens.value > 0) || !manager.areNotificationsEnabled()) return@forEachMotionEvent
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(Res.string.notification_channel), NotificationManager.IMPORTANCE_HIGH)
                    .apply { description = getString(Res.string.notification_channel_description) },
            )
        }
        val open = Intent(context, activity)
            .putExtra(EXTRA_CAMERA_ID, event.cameraId.value)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val picture = event.jpeg?.let { decodeSmall(it, PICTURE_SIDE) }?.oriented(event.orientation)
        val notification = notificationBuilder(context)
            .setSmallIcon(icon)
            .setContentTitle(event.title())
            .setWhen(event.at.toEpochMilliseconds())
            .setShowWhen(true)
            .setCategory(Notification.CATEGORY_EVENT)
            .setAutoCancel(true)
            .setContentIntent(
                PendingIntent.getActivity(
                    context,
                    event.cameraId.hashCode(),
                    open,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .apply { if (picture != null) setLargeIcon(picture).setStyle(Notification.BigPictureStyle().bigPicture(picture)) }
            .build()
        // One notification per camera; a newer event replaces the older one.
        manager.notify(event.cameraId.value, MOTION_ID, notification)
        posted += event.cameraId.value
    }
}

/** Those [posted] and any left from before, which Android lists; the background services' notifications have no tag. */
private fun NotificationManager.cancelMotionNotifications(posted: MutableSet<String>) {
    (posted + activeNotifications.filter { it.id == MOTION_ID && it.tag != null }.map { it.tag }).forEach { cancel(it, MOTION_ID) }
    posted.clear()
}

@Suppress("DEPRECATION")
private fun notificationBuilder(context: Context): Notification.Builder =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Notification.Builder(context, CHANNEL_ID)
    } else {
        // Before channels, the notification itself says how loud it is.
        Notification.Builder(context).setPriority(Notification.PRIORITY_HIGH).setDefaults(Notification.DEFAULT_ALL)
    }

/** How many of Vigil's screens are visible. */
private fun Application.screensInSight(): StateFlow<Int> {
    val started = MutableStateFlow(0)
    registerActivityLifecycleCallbacks(
        object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) = started.update { it + 1 }

            override fun onActivityStopped(activity: Activity) = started.update { it - 1 }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit

            override fun onActivityResumed(activity: Activity) = Unit

            override fun onActivityPaused(activity: Activity) = Unit

            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit

            override fun onActivityDestroyed(activity: Activity) = Unit
        },
    )
    return started.asStateFlow()
}

/** Passes `true` on at once and `false` after [LINGER], so a glance at another app costs no reconnecting. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun Flow<Boolean>.lingering(): Flow<Boolean> = distinctUntilChanged().transformLatest {
    if (!it) delay(LINGER)
    emit(it)
}

private val LINGER = 30.seconds

private fun isInForeground(): Boolean {
    val state = ActivityManager.RunningAppProcessInfo()
    ActivityManager.getMyMemoryState(state)
    return state.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND
}

/** This picture turned the way its camera is set to show it. */
fun Bitmap.oriented(orientation: PictureOrientation): Bitmap {
    if (orientation == PictureOrientation()) return this
    val matrix = Matrix().apply {
        postRotate(orientation.rotation.degrees.toFloat())
        if (orientation.mirrored) postScale(-1f, 1f)
    }
    return Bitmap.createBitmap(this, 0, 0, width, height, matrix, true)
}
