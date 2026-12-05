package io.github.tiper.vigil.crash

import io.github.tiper.vigil.data.PlatformContext

internal actual fun catchCrashes(context: PlatformContext, keep: (trace: String, version: String?, platform: String) -> Unit) {
    // Set by the launcher jpackage makes; missing when run from Gradle.
    val version = System.getProperty("jpackage.app-version")
    val platform = "${System.getProperty("os.name")} ${System.getProperty("os.version")} (${System.getProperty("os.arch")}), Java ${System.getProperty("java.version")}"
    val before = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, error ->
        runCatching { keep(error.stackTraceToString(), version, platform) }
        if (before != null) before.uncaughtException(thread, error) else error.printStackTrace()
    }
}
