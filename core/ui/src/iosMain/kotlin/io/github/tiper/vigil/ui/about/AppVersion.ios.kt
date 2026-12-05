package io.github.tiper.vigil.ui.about

import androidx.compose.runtime.Composable
import platform.Foundation.NSBundle

@Composable
actual fun appVersion(): String? = NSBundle.mainBundle.infoDictionary?.get("CFBundleShortVersionString") as? String
