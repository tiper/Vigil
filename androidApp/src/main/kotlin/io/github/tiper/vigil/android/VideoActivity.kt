package io.github.tiper.vigil.android

import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import io.github.tiper.vigil.ui.feed.SavedVideo
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Plays one saved video, full screen. It ends when Vigil is left, so that coming back goes through
 * the app lock rather than to what it was playing.
 */
class VideoActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // Light icons, over black whatever the phone's theme.
        enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        hidePreview()
        val video = intent.data ?: return finish()
        // A file in Vigil's own folder, before Android 10, has no address to hand to another app.
        setContent { SavedVideo(video, onBack = ::finish, onOpenElsewhere = ::openElsewhere.takeIf { video.scheme == "content" }) }
    }

    /** Keeps the video out of the app switcher: always from Android 13 on, and before that while the app lock is on. */
    private fun hidePreview() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return setRecentsScreenshotEnabled(false)
        // Older Android has only this, which stops screenshots of the video too, so it's only for when the lock is on.
        lifecycleScope.launch {
            if ((application as VigilApplication).graph.appLock.isEnabled.first()) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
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
