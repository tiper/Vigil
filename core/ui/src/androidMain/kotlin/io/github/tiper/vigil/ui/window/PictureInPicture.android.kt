package io.github.tiper.vigil.ui.window

import android.app.PictureInPictureParams
import android.content.pm.PackageManager
import android.os.Build
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer

@Composable
actual fun rememberPictureInPicture(available: Boolean, portrait: Boolean): PictureInPicture {
    val activity = LocalActivity.current as? ComponentActivity ?: return NoPictureInPicture
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return NoPictureInPicture
    if (!activity.packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return NoPictureInPicture
    val pictureInPicture = remember(activity) { ActivityPictureInPicture(activity) }
    pictureInPicture.available = available
    pictureInPicture.portrait = portrait
    DisposableEffect(activity) {
        val listener = Consumer<PictureInPictureModeChangedInfo> { pictureInPicture.isActive = it.isInPictureInPictureMode }
        activity.addOnPictureInPictureModeChangedListener(listener)
        onDispose { activity.removeOnPictureInPictureModeChangedListener(listener) }
    }
    return pictureInPicture
}

@RequiresApi(Build.VERSION_CODES.O)
private class ActivityPictureInPicture(private val activity: ComponentActivity) : PictureInPicture {
    override var isActive by mutableStateOf(activity.isInPictureInPictureMode)
    var available by mutableStateOf(false)
    var portrait = false

    override val canEnter: Boolean get() = available

    fun params(): PictureInPictureParams.Builder =
        PictureInPictureParams.Builder().setAspectRatio(if (portrait) Rational(9, 16) else Rational(16, 9))

    override fun enter() {
        if (available) runCatching { activity.enterPictureInPictureMode(params().build()) }
    }
}
