package io.github.tiper.vigil.android

import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import io.github.tiper.vigil.App
import io.github.tiper.vigil.android.devicecamera.DeviceCameraService
import io.github.tiper.vigil.android.watch.WatchService
import io.github.tiper.vigil.android.widget.CameraWidgets
import io.github.tiper.vigil.di.AppGraph
import io.github.tiper.vigil.notifications.EXTRA_CAMERA_ID
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** Cameras to open, from tapped motion notifications. */
    private val cameraRequests = Channel<String>(Channel.CONFLATED)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handle(intent)
        val graph = (application as VigilApplication).graph
        hidePreviewWhileLocked(graph)
        setContent { App(graph, cameraRequests.receiveAsFlow()) }
    }

    /** With the app lock on, the app switcher mustn't show what the lock is hiding. */
    private fun hidePreviewWhileLocked(graph: AppGraph) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        lifecycleScope.launch { graph.appLock.isEnabled.collect { setRecentsScreenshotEnabled(!it) } }
    }

    override fun onStart() {
        super.onStart()
        WatchService.tryAgain()
    }

    /**
     * On screen, the camera service may start, and take the microphone, as it may not from the
     * background. On resuming rather than starting, so that comes after a permission was just granted.
     */
    override fun onResume() {
        super.onResume()
        DeviceCameraService.tryAgain()
    }

    /** Home is where the widgets are, so they get new pictures on the way there. */
    override fun onStop() {
        super.onStop()
        CameraWidgets.refresh(applicationContext)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent) {
        intent.getStringExtra(EXTRA_CAMERA_ID)?.let(cameraRequests::trySend)
    }
}
