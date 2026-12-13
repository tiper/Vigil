package io.github.tiper.vigil.android.devicecamera

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.annotation.SuppressLint
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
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
 * with a button that turns it off. While the phone may pause Vigil to save the battery it also says
 * so, with a button that asks to let Vigil run: after a restart the camera comes back with nobody
 * opening Vigil's screen, where the same is asked.
 */
internal fun Context.deviceCameraNotification(viewers: Int, needsOpening: Boolean = false): Notification {
    val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    val turnOff = Intent(this, DeviceCameraService::class.java).setAction(ACTION_TURN_OFF_DEVICE_CAMERA)
    val off = PendingIntent.getService(this, 2, turnOff, PendingIntent.FLAG_IMMUTABLE)
    val status = when {
        needsOpening -> getString(R.string.device_camera_needs_opening)
        viewers == 0 -> getString(R.string.device_camera_nobody)
        else -> resources.getQuantityString(R.plurals.device_camera_viewers, viewers, viewers)
    }
    val keepRunning = keepRunningIntent()?.takeIf { asksToKeepRunning(needsOpening, mayBePaused()) }
    return notificationBuilder()
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(getString(R.string.device_camera_title))
        .setContentText(status)
        .apply {
            if (keepRunning != null) {
                setStyle(Notification.BigTextStyle().bigText("$status\n${getString(R.string.device_camera_may_be_paused)}"))
                val allow = PendingIntent.getActivity(this@deviceCameraNotification, 3, keepRunning, PendingIntent.FLAG_IMMUTABLE)
                addAction(Notification.Action.Builder(null, getString(R.string.device_camera_keep_running), allow).build())
            }
        }
        .setContentIntent(open)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .addAction(Notification.Action.Builder(null, getString(R.string.device_camera_turn_off), off).build())
        .build()
}

/**
 * Whether the notification asks to let Vigil run in the background. Not while it asks for Vigil to be
 * opened: that comes first, and Vigil's screen then asks the same.
 */
internal fun asksToKeepRunning(needsOpening: Boolean, mayBePaused: Boolean): Boolean = mayBePaused && !needsOpening

/** Android pauses apps to save the battery unless the user lets one run. */
private fun Context.mayBePaused(): Boolean =
    !getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

/**
 * Android's question whether Vigil may run in the background, else its list of apps it lets run,
 * whichever this phone has: a notification's button can't try one and fall back to the next once
 * pressed, and `null` takes the button away.
 */
@SuppressLint("BatteryLife") // Vigil isn't on Google Play, whose policy is what the check is about.
private fun Context.keepRunningIntent(): Intent? =
    listOf(
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", packageName, null)),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
    ).firstOrNull { it.resolveActivity(packageManager) != null }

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
