package io.github.tiper.vigil.ui.about

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

@Composable
actual fun appVersion(): String? {
    val context = LocalContext.current
    return context.packageManager.getPackageInfo(context.packageName, 0).versionName
}
