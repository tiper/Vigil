package io.github.tiper.vigil.ui.devicecamera

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

@Composable
actual fun rememberDeviceCameraAccess(): DeviceCameraAccess? {
    val context = LocalContext.current
    // What to do with the answer to the question on screen. There's only ever one.
    val pending = remember { arrayOfNulls<(Boolean) -> Unit>(1) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        pending[0]?.invoke(allowed)
        pending[0] = null
    }
    return remember {
        fun request(permission: String, onAnswer: (Boolean) -> Unit) {
            if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) return onAnswer(true)
            pending[0] = onAnswer
            launcher.launch(permission)
        }
        // A TV, for one, has none.
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) return@remember null
        val app = Uri.fromParts("package", context.packageName, null)
        // Vigil's own page: where a refusal is undone, and the nearest when a screen is missing.
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)
        DeviceCameraAccess(
            requestCamera = { request(Manifest.permission.CAMERA, it) },
            requestMicrophone = { request(Manifest.permission.RECORD_AUDIO, it) },
            openSettings = { context.startFirst(details) },
            // Android 10 and older let a camera service restarted in the background use the camera.
            reopening = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Reopening(
                    allowed = { Settings.canDrawOverlays(context) },
                    // Low-memory phones may have no such screen.
                    allow = { context.startFirst(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, app), details) },
                )
            } else {
                null
            },
            keepRunning = keepRunning(context, app, details),
        )
    }
}

private fun keepRunning(context: Context, app: Uri, details: Intent): KeepRunning {
    val power = context.getSystemService(PowerManager::class.java)
    val makerList = MakerAppLists.onThisPhone(Build.MANUFACTURER) { screen ->
        // One that's there may still be the maker's alone: not exported, or behind its own permission.
        val activity = context.packageManager.resolveActivity(screen.intent(), 0)?.activityInfo
        activity != null && activity.exported &&
            (activity.permission == null || context.checkSelfPermission(activity.permission) == PackageManager.PERMISSION_GRANTED)
    }
    return KeepRunning(
        onCharger = context.onCharger(),
        allowed = { power.isIgnoringBatteryOptimizations(context.packageName) },
        allow = { context.askToKeepRunning() },
        // The next where one still won't open; Vigil's own page last.
        makerList = makerList.firstOrNull()?.let { first ->
            MakerList(
                open = { context.startFirst(*makerList.map { it.intent() }.toTypedArray(), details) },
                isAppLaunch = first.isAppLaunch,
            )
        },
    )
}

/** Whether the device is on a charger: now, as Android keeps the last answer, then at each change. */
private fun Context.onCharger(): Flow<Boolean> = callbackFlow {
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            trySend(intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0)
        }
    }
    registerReceiver(receiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    awaitClose { unregisterReceiver(receiver) }
}.conflate().distinctUntilChanged()

/**
 * Asks to let Vigil run in the background: in Android's dialog where the phone has one, else in its
 * battery optimisation list (where Vigil is under all apps), else on Vigil's own page. `false` when
 * none of them opens.
 */
// Asking in a dialog, where the phone has one: Google Play's policy limits it, and Vigil isn't on Play.
@SuppressLint("BatteryLife")
fun Context.askToKeepRunning(): Boolean {
    val app = Uri.fromParts("package", packageName, null)
    return startFirst(
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app),
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app),
    )
}

private fun SystemScreen.intent() = Intent().setComponent(ComponentName(packageName, className))

/** Opens the first of [intents] the phone has and lets Vigil open; `false` when none does. */
private fun Context.startFirst(vararg intents: Intent): Boolean {
    for (intent in intents) {
        try {
            startActivity(intent)
            return true
        } catch (_: ActivityNotFoundException) {
        } catch (_: SecurityException) {
            // A maker's screen that resolves but isn't exported.
        }
    }
    return false
}
