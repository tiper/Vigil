package io.github.tiper.vigil.android.devicecamera

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Process
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import io.github.tiper.vigil.di.AppGraph
import io.github.tiper.vigil.domain.model.CameraMoment
import io.github.tiper.vigil.domain.model.DeviceCameraInterruption
import io.github.tiper.vigil.domain.model.closedSince
import io.github.tiper.vigil.domain.model.interrupted
import io.github.tiper.vigil.domain.model.pausedBetween
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.delay

/**
 * Notices, until cancelled, when the phone pauses Vigil while it's a camera, and first whether it was
 * closed since it last was one. The makers' own settings that do it can't be read, so what they did
 * is all there is to go by. Call it once the camera's service runs.
 */
internal suspend fun Context.watchForInterruptions(graph: AppGraph): Nothing {
    suspend fun tell(interruption: DeviceCameraInterruption) {
        Log.w("VigilCamera", "${interruption.kind} while being a camera, last running at ${interruption.at}")
        // One that couldn't be kept mustn't end the watch.
        catching("keep an interruption") { graph.updateDeviceCamera { it.interrupted(interruption) } }
    }

    val kept = lastRan()
    // Neither changes while Vigil runs.
    val boot = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, 0)
    val install = packageManager.getPackageInfo(packageName, 0).lastUpdateTime
    fun now() = CameraMoment(Clock.System.now(), SystemClock.elapsedRealtime().milliseconds, boot, install)

    // When Vigil started, not the camera: Android may have brought Vigil back long before letting it have that.
    val started = now().copy(sinceBoot = Process.getStartElapsedRealtime().milliseconds)
    kept.moment()?.let { closedSince(it, started, failedAt = failedAfter(it.at)) }?.let { tell(it) }
    var before = now()
    var nextWrite = Duration.ZERO
    try {
        while (true) {
            val now = now()
            pausedBetween(before, now)?.let { tell(it) }
            before = now
            if (now.sinceBoot >= nextWrite) {
                kept.write(now)
                nextWrite = now.sinceBoot + WRITTEN_EVERY
            }
            delay(TICK)
        }
    } finally {
        // The camera was turned off, so Vigil isn't expected to run on. Being closed never gets here.
        forgetLastRan()
    }
}

/** The camera is off, also where the service wasn't running to notice: Vigil isn't expected to run on. */
internal fun Context.forgetLastRan() = lastRan().edit().clear().apply()

/**
 * When Vigil ended, after [at], without the phone's maker or someone closing it: it failed, Android
 * needed the memory, a permission was taken back, or its Android user was stopped. `null` if it
 * ended otherwise or the phone doesn't say: Android 10 and older never do, and some newer phones
 * call it only killed when they needed the memory.
 */
private fun Context.failedAfter(at: Instant): Instant? {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
    val ends = getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(packageName, 0, 0)
    val end = ends.filter { it.timestamp >= at.toEpochMilliseconds() }.minByOrNull { it.timestamp } ?: return null
    Log.i("VigilCamera", "Vigil had ended: $end")
    return when (end.reason) {
        ApplicationExitInfo.REASON_ANR,
        ApplicationExitInfo.REASON_CRASH,
        ApplicationExitInfo.REASON_CRASH_NATIVE,
        ApplicationExitInfo.REASON_DEPENDENCY_DIED,
        ApplicationExitInfo.REASON_EXIT_SELF,
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE,
        ApplicationExitInfo.REASON_LOW_MEMORY,
        ApplicationExitInfo.REASON_PERMISSION_CHANGE,
        ApplicationExitInfo.REASON_USER_STOPPED,
        -> Instant.fromEpochMilliseconds(end.timestamp)
        else -> null
    }
}

private fun Context.lastRan(): SharedPreferences = getSharedPreferences("device-camera-last-ran", Context.MODE_PRIVATE)

private fun SharedPreferences.moment(): CameraMoment? {
    if (!contains(AT)) return null
    return CameraMoment(Instant.fromEpochMilliseconds(getLong(AT, 0)), getLong(SINCE_BOOT, 0).milliseconds, getInt(BOOT, 0), getLong(INSTALL, 0))
}

private fun SharedPreferences.write(moment: CameraMoment) = edit()
    .putLong(AT, moment.at.toEpochMilliseconds())
    .putLong(SINCE_BOOT, moment.sinceBoot.inWholeMilliseconds)
    .putInt(BOOT, moment.boot)
    .putLong(INSTALL, moment.install)
    .apply()

/** Short, as a phone that pauses Vigil may let it run for only a few seconds in between. */
private val TICK = 5.seconds

/** Seldom, to spare old storage; it's also how closely it's known when Vigil was closed. */
private val WRITTEN_EVERY = 1.minutes

private const val AT = "at"
private const val SINCE_BOOT = "since-boot"
private const val BOOT = "boot"
private const val INSTALL = "install"
