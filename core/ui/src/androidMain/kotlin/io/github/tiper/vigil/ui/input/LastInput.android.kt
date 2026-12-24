package io.github.tiper.vigil.ui.input

import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

/** A TV, or anything else with no touchscreen. The window's own input mode says "keyboard" on a phone too, until it has settled. */
@Composable
internal actual fun startsOnKeys(): Boolean {
    val context = LocalContext.current
    val type = LocalConfiguration.current.uiMode and Configuration.UI_MODE_TYPE_MASK
    return type == Configuration.UI_MODE_TYPE_TELEVISION ||
        remember(context) { !context.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN) }
}
