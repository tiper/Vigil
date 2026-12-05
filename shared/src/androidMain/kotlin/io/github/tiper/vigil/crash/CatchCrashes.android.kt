package io.github.tiper.vigil.crash

import android.os.Build
import io.github.tiper.vigil.data.PlatformContext

internal actual fun catchCrashes(context: PlatformContext, keep: (trace: String, version: String?, platform: String) -> Unit) {
    val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()
    val platform = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}, ${Build.MANUFACTURER} ${Build.MODEL})"
    val system = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        runCatching { keep(error.stackTraceToString(), version, platform) }
        system?.uncaughtException(thread, error)
    }
}
