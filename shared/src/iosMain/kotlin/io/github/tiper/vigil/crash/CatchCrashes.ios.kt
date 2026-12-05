package io.github.tiper.vigil.crash

import io.github.tiper.vigil.data.PlatformContext
import kotlin.experimental.ExperimentalNativeApi
import platform.Foundation.NSBundle
import platform.UIKit.UIDevice

@OptIn(ExperimentalNativeApi::class)
internal actual fun catchCrashes(context: PlatformContext, keep: (trace: String, version: String?, platform: String) -> Unit) {
    val version = NSBundle.mainBundle.infoDictionary?.get("CFBundleShortVersionString") as? String
    // Read now: UIKit is for the main thread, and a crash can happen on any.
    val platform = UIDevice.currentDevice.let { "${it.systemName} ${it.systemVersion} (${it.model})" }
    var before: ReportUnhandledExceptionHook? = null
    before = setUnhandledExceptionHook { error ->
        runCatching { keep(error.stackTraceToString(), version, platform) }
        before?.invoke(error)
    }
}
