package io.github.tiper.vigil.android.devicecamera

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.text.format.DateUtils
import io.github.tiper.vigil.android.MainActivity
import io.github.tiper.vigil.android.R
import io.github.tiper.vigil.domain.model.DeviceCameraInterruption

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
 * with a button that turns it off. While Android's battery optimisation covers Vigil it also says
 * the phone may pause it, with a button that asks to let Vigil run, where nobody may open Vigil's
 * screen, which asks the same: after a restart, Vigil may bring the camera back by itself. After an
 * [interruption] it says that, and where Vigil says what to do. Neither while it asks for Vigil to
 * be opened, which comes first.
 */
internal fun Context.deviceCameraNotification(viewers: Int, needsOpening: Boolean = false, interruption: DeviceCameraInterruption? = null): Notification {
    val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    val turnOff = Intent(this, DeviceCameraService::class.java).setAction(ACTION_TURN_OFF_DEVICE_CAMERA)
    val off = PendingIntent.getService(this, 2, turnOff, PendingIntent.FLAG_IMMUTABLE)
    val status = when {
        needsOpening -> getString(R.string.device_camera_needs_opening)
        viewers == 0 -> getString(R.string.device_camera_nobody)
        else -> resources.getQuantityString(R.plurals.device_camera_viewers, viewers, viewers)
    }
    return notificationBuilder()
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle(getString(R.string.device_camera_title))
        .setContentText(status)
        .apply {
            if (needsOpening) return@apply
            val optimised = batteryOptimised()
            if (interruption != null) {
                val told = told(interruption)
                setContentText("$status · $told")
                setStyle(Notification.BigTextStyle().bigText("$status\n$told. ${getString(R.string.device_camera_interrupted)}"))
            } else if (optimised) {
                setStyle(Notification.BigTextStyle().bigText("$status\n${getString(R.string.device_camera_may_be_paused)}"))
            }
            if (optimised) {
                val ask = PendingIntent.getActivity(this@deviceCameraNotification, 3, Intent(this@deviceCameraNotification, KeepRunningActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
                addAction(Notification.Action.Builder(null, getString(R.string.device_camera_keep_running), ask).build())
            }
        }
        .setContentIntent(open)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .addAction(Notification.Action.Builder(null, getString(R.string.device_camera_turn_off), off).build())
        .build()
}

/** With the day, as a notification stays as it was made and may be read days later. */
private fun Context.told(interruption: DeviceCameraInterruption): String {
    val text = when (interruption.kind) {
        DeviceCameraInterruption.Kind.Paused -> R.string.device_camera_was_paused
        DeviceCameraInterruption.Kind.Closed -> R.string.device_camera_was_closed
    }
    return getString(text, DateUtils.formatDateTime(this, interruption.at.toEpochMilliseconds(), WHEN))
}

private const val WHEN = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_SHOW_TIME

/**
 * Whether Android's battery optimisation still covers Vigil. A maker's own list, which can't be read,
 * may pause it all the same; only Vigil's screen asks about that.
 */
private fun Context.batteryOptimised(): Boolean =
    !getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

/** Shows or updates the notification without making the service a foreground one again. */
internal fun Context.showDeviceCameraNotification(viewers: Int, needsOpening: Boolean = false, interruption: DeviceCameraInterruption? = null) {
    getSystemService(NotificationManager::class.java).notify(DEVICE_CAMERA_NOTIFICATION_ID, deviceCameraNotification(viewers, needsOpening, interruption))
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
