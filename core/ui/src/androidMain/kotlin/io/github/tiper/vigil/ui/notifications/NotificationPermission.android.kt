package io.github.tiper.vigil.ui.notifications

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect

@Composable
actual fun rememberNotificationAccess(): NotificationAccess {
    val context = LocalContext.current
    fun check() = context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    var allowed by remember { mutableStateOf(check()) }
    // Coming back from the system's settings.
    LifecycleResumeEffect(Unit) {
        allowed = check()
        onPauseOrDispose {}
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed = check() }
    return remember {
        NotificationAccess(
            isAllowed = { allowed },
            request = {
                val needed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                if (needed) launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
            openSettings = { context.startActivity(settingsIntent(context)) },
        )
    }
}

private fun settingsIntent(context: Context): Intent =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
    } else {
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
    }

actual val canWatchInBackground: Boolean = true
