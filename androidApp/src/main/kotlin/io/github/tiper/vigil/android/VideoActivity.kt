package io.github.tiper.vigil.android

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import io.github.tiper.vigil.ui.feed.SavedVideo

/**
 * Plays one saved video, full screen. It ends when Vigil is left, so that coming back goes through
 * the app lock rather than to what it was playing.
 */
class VideoActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // Light icons, over black whatever the phone's theme.
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setRecentsScreenshotEnabled(false)
        val video = intent.data ?: return finish()
        // A file in Vigil's own folder, before Android 10, has no address to hand to another app.
        setContent { SavedVideo(video, onBack = ::finish, onOpenElsewhere = ::openElsewhere.takeIf { video.scheme == "content" }) }
    }

    private fun openElsewhere() {
        val elsewhere = Intent(Intent.ACTION_VIEW).setDataAndType(intent.data, intent.type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        startActivity(Intent.createChooser(elsewhere, null))
    }

    override fun onPause() {
        super.onPause()
        (application as VigilApplication).graph.appLock.onCovered()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) finish()
    }
}
