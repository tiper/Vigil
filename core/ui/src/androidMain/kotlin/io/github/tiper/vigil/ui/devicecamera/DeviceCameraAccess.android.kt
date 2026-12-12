package io.github.tiper.vigil.ui.devicecamera

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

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
        val openSettings = { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)) }
        DeviceCameraAccess(
            requestCamera = { request(Manifest.permission.CAMERA, it) },
            requestMicrophone = { request(Manifest.permission.RECORD_AUDIO, it) },
            openSettings = openSettings,
            // Android 10 and older let a camera service restarted in the background use the camera.
            reopening = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Reopening(
                    allowed = { Settings.canDrawOverlays(context) },
                    allow = {
                        try {
                            context.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, app))
                        } catch (_: ActivityNotFoundException) {
                            // Low-memory phones may have no such screen; Vigil's own page is the nearest.
                            openSettings()
                        }
                    },
                )
            } else {
                null
            },
        )
    }
}
