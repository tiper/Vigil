package io.github.tiper.vigil.android.devicecamera

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import io.github.tiper.vigil.android.MainActivity
import io.github.tiper.vigil.android.R

internal const val DEVICE_CAMERA_NOTIFICATION_ID = 2
private const val CHANNEL_ID = "device-camera"

/** What the notification's button sends [DeviceCameraService]. */
internal const val ACTION_TURN_OFF_DEVICE_CAMERA = "io.github.tiper.vigil.TURN_OFF_DEVICE_CAMERA"

/** Where the notification goes, made once: Android keeps it. */
internal fun Context.createDeviceCameraChannel() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.device_camera_channel), NotificationManager.IMPORTANCE_LOW),
        )
    }
}

/**
 * What the device being a camera shows while it is: how many watch, or that Vigil needs opening,
 * with a button that turns it off.
 */
internal fun Context.deviceCameraNotification(viewers: Int, needsOpening: Boolean = false): Notification {
    val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    val turnOff = Intent(this, DeviceCameraService::class.java).setAction(ACTION_TURN_OFF_DEVICE_CAMERA)
    val off = PendingIntent.getService(this, 2, turnOff, PendingIntent.FLAG_IMMUTABLE)
    return notificationBuilder()
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(getString(R.string.device_camera_title))
        .setContentText(
            when {
                needsOpening -> getString(R.string.device_camera_needs_opening)
                viewers == 0 -> getString(R.string.device_camera_nobody)
                else -> resources.getQuantityString(R.plurals.device_camera_viewers, viewers, viewers)
            },
        )
        .setContentIntent(open)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .addAction(Notification.Action.Builder(null, getString(R.string.device_camera_turn_off), off).build())
        .build()
}

/** Shows or updates the notification without making the service a foreground one again. */
internal fun Context.showDeviceCameraNotification(viewers: Int, needsOpening: Boolean = false) {
    getSystemService(NotificationManager::class.java).notify(DEVICE_CAMERA_NOTIFICATION_ID, deviceCameraNotification(viewers, needsOpening))
}

/** Takes it away, also the one asking to open Vigil, which outlives a service Android didn't let start. */
internal fun Context.cancelDeviceCameraNotification() {
    getSystemService(NotificationManager::class.java).cancel(DEVICE_CAMERA_NOTIFICATION_ID)
}

@Suppress("DEPRECATION")
private fun Context.notificationBuilder(): Notification.Builder =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Notification.Builder(this, CHANNEL_ID)
    } else {
        Notification.Builder(this).setPriority(Notification.PRIORITY_LOW)
    }
